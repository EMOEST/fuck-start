param(
  [Parameter(Mandatory = $true)][string]$Action,
  [string]$Payload = ''
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

$SourceMap = @{
  'hkcu-run'   = @('CurrentUser', 'Software\Microsoft\Windows\CurrentVersion\Run')
  'hklm-run'   = @('LocalMachine', 'Software\Microsoft\Windows\CurrentVersion\Run')
  'hklm-run32' = @('LocalMachine', 'Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Run')
}
$StorePath = 'Software\LiquidGlassStartup\Disabled'

function Emit($obj) {
  [Console]::Out.WriteLine(($obj | ConvertTo-Json -Depth 6 -Compress))
}

function Read-Payload {
  if ([string]::IsNullOrWhiteSpace($Payload)) { return $null }
  $text = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($Payload))
  return $text | ConvertFrom-Json
}

function Get-Hive([string]$name) {
  if ($name -eq 'CurrentUser') { return [Microsoft.Win32.Registry]::CurrentUser }
  if ($name -eq 'LocalMachine') { return [Microsoft.Win32.Registry]::LocalMachine }
  throw "unknown hive: $name"
}

function Read-KeyValues([string]$hiveName, [string]$subKey) {
  $out = New-Object System.Collections.ArrayList
  $key = (Get-Hive $hiveName).OpenSubKey($subKey, $false)
  if ($null -eq $key) { return $out }
  try {
    foreach ($n in $key.GetValueNames()) {
      if ([string]::IsNullOrEmpty($n)) { continue }
      $v = $key.GetValue($n, $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
      $kind = $key.GetValueKind($n).ToString()
      if ($v -is [array]) { $v = ($v -join "`n") }
      [void]$out.Add([ordered]@{ name = $n; value = [string]$v; kind = $kind })
    }
  } finally { $key.Close() }
  return $out
}

function Get-KeyValue([string]$hiveName, [string]$subKey, [string]$name) {
  $key = (Get-Hive $hiveName).OpenSubKey($subKey, $false)
  if ($null -eq $key) { return $null }
  try {
    if (@($key.GetValueNames()) -notcontains $name) { return $null }
    $v = $key.GetValue($name, $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
    $kind = $key.GetValueKind($name).ToString()
    if ($v -is [array]) { $v = ($v -join "`n") }
    return [ordered]@{ name = $name; value = [string]$v; kind = $kind }
  } finally { $key.Close() }
}

function Set-KeyValue([string]$hiveName, [string]$subKey, [string]$name, [string]$value, [string]$kind) {
  $key = (Get-Hive $hiveName).CreateSubKey($subKey)
  try {
    if ($kind -eq 'ExpandString') {
      $key.SetValue($name, $value, [Microsoft.Win32.RegistryValueKind]::ExpandString)
    } elseif ($kind -eq 'MultiString') {
      $key.SetValue($name, [string[]]($value -split "`n"), [Microsoft.Win32.RegistryValueKind]::MultiString)
    } else {
      $key.SetValue($name, $value, [Microsoft.Win32.RegistryValueKind]::String)
    }
  } finally { $key.Close() }
}

function Remove-KeyValue([string]$hiveName, [string]$subKey, [string]$name) {
  $key = (Get-Hive $hiveName).OpenSubKey($subKey, $true)
  if ($null -eq $key) { throw "registry key not found" }
  try {
    if (@($key.GetValueNames()) -notcontains $name) { throw "value not found: $name" }
    $key.DeleteValue($name, $false)
  } finally { $key.Close() }
}

function Encode-Token([string]$json) {
  return [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($json)).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

function Decode-Token([string]$token) {
  $t = $token.Replace('-', '+').Replace('_', '/')
  switch ($t.Length % 4) { 2 { $t += '==' } 3 { $t += '=' } }
  $json = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($t))
  return $json | ConvertFrom-Json
}

try {
  switch ($Action) {
    'list' {
      $sources = [ordered]@{}
      foreach ($id in $SourceMap.Keys) {
        $src = $SourceMap[$id]
        $sources[$id] = @(Read-KeyValues $src[0] $src[1])
      }
      $disabled = @(Read-KeyValues 'CurrentUser' $StorePath)
      Emit ([ordered]@{ ok = $true; sources = $sources; disabled = $disabled })
    }

    'disable' {
      $p = Read-Payload
      if (-not $SourceMap.ContainsKey([string]$p.sourceId)) { throw "unknown source: $($p.sourceId)" }
      $src = $SourceMap[[string]$p.sourceId]
      $cur = Get-KeyValue $src[0] $src[1] ([string]$p.name)
      if ($null -eq $cur) { throw "value not found: $($p.name)" }
      $meta = [ordered]@{ sourceId = [string]$p.sourceId; name = [string]$p.name; kind = $cur.kind } | ConvertTo-Json -Compress
      $token = Encode-Token $meta
      Set-KeyValue 'CurrentUser' $StorePath $token $cur.value 'String'
      Remove-KeyValue $src[0] $src[1] ([string]$p.name)
      Emit ([ordered]@{ ok = $true; token = $token })
    }

    'enable' {
      $p = Read-Payload
      $meta = Decode-Token ([string]$p.token)
      if (-not $SourceMap.ContainsKey([string]$meta.sourceId)) { throw "unknown source: $($meta.sourceId)" }
      $stored = Get-KeyValue 'CurrentUser' $StorePath ([string]$p.token)
      if ($null -eq $stored) { throw "disabled entry not found" }
      $src = $SourceMap[[string]$meta.sourceId]
      Set-KeyValue $src[0] $src[1] ([string]$meta.name) $stored.value ([string]$meta.kind)
      Remove-KeyValue 'CurrentUser' $StorePath ([string]$p.token)
      Emit ([ordered]@{ ok = $true })
    }

    'delete' {
      $p = Read-Payload
      if (-not $SourceMap.ContainsKey([string]$p.sourceId)) { throw "unknown source: $($p.sourceId)" }
      $src = $SourceMap[[string]$p.sourceId]
      Remove-KeyValue $src[0] $src[1] ([string]$p.name)
      Emit ([ordered]@{ ok = $true })
    }

    'deleteDisabled' {
      $p = Read-Payload
      Remove-KeyValue 'CurrentUser' $StorePath ([string]$p.token)
      Emit ([ordered]@{ ok = $true })
    }

    'add' {
      $p = Read-Payload
      $src = $SourceMap['hkcu-run']
      $existing = Get-KeyValue $src[0] $src[1] ([string]$p.name)
      if ($null -ne $existing) { throw "exists: $($p.name)" }
      Set-KeyValue $src[0] $src[1] ([string]$p.name) ([string]$p.value) 'String'
      Emit ([ordered]@{ ok = $true })
    }

    default { throw "unknown action: $Action" }
  }
} catch {
  Emit ([ordered]@{ ok = $false; error = $_.Exception.Message })
}
