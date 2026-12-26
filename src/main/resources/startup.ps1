# 由 app.liquidstartup.startup.StartupRepository 以 stdin 方式注入 $Action / $Payload 后执行
# （powershell.exe -Command -，脚本不落盘，也不受过严的脚本执行策略限制）。
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$script:LangMode = 'FullLanguage'
try { $script:LangMode = [string]$ExecutionContext.SessionState.LanguageMode } catch { }
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

# 由 app.liquidstartup.startup.StartupRepository 调用；UTF-8 TSV 行协议：
#   list -> I / S / A / D / T / E 行 + DONE
#   其他 -> OK[<TAB>data] / CANCELLED / ERR[<TAB>CODE<TAB>]b64(message)
# Payload = base64(UTF-8(JSON))，从标准输入读取（-Payload 参数仅作兼容兜底）。

$SA_PATH = 'Software\Microsoft\Windows\CurrentVersion\Explorer\StartupApproved'
$RUN_PATH = 'Software\Microsoft\Windows\CurrentVersion\Run'
$RUNONCE_PATH = 'Software\Microsoft\Windows\CurrentVersion\RunOnce'
$STORE_PATH = 'Software\LiquidGlassStartup\Disabled'

# 每个来源：Hive/View 决定读写哪个注册表视图；Approval 是它在 StartupApproved 下的标记键（同 hive，64 位视图）
$Sources = [ordered]@{
  'hkcu-run'       = @{ Hive = 'HKCU'; View = '64'; Path = $RUN_PATH;     Approval = @{ Hive = 'HKCU'; Sub = 'Run' };           Kind = 'Run' }
  'hklm-run'       = @{ Hive = 'HKLM'; View = '64'; Path = $RUN_PATH;     Approval = @{ Hive = 'HKLM'; Sub = 'Run' };           Kind = 'Run' }
  'hklm-run32'     = @{ Hive = 'HKLM'; View = '32'; Path = $RUN_PATH;     Approval = @{ Hive = 'HKLM'; Sub = 'Run32' };         Kind = 'Run' }
  'hkcu-runonce'   = @{ Hive = 'HKCU'; View = '64'; Path = $RUNONCE_PATH; Approval = $null;                                   Kind = 'RunOnce' }
  'hklm-runonce'   = @{ Hive = 'HKLM'; View = '64'; Path = $RUNONCE_PATH; Approval = $null;                                   Kind = 'RunOnce' }
  'hklm-runonce32' = @{ Hive = 'HKLM'; View = '32'; Path = $RUNONCE_PATH; Approval = $null;                                   Kind = 'RunOnce' }
  'startup-user'   = @{ Hive = 'HKCU'; View = '64'; Path = $null;         Approval = @{ Hive = 'HKCU'; Sub = 'StartupFolder' }; Kind = 'Folder' }
  'startup-common' = @{ Hive = 'HKLM'; View = '64'; Path = $null;         Approval = @{ Hive = 'HKLM'; Sub = 'StartupFolder' }; Kind = 'Folder' }
}

function Out-Line([string]$s) { [Console]::Out.WriteLine($s) }

function To-B64([string]$s) {
  if ($null -eq $s) { return '' }
  return [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($s))
}

function Read-Payload {
  $raw = $Payload
  if ([string]::IsNullOrWhiteSpace($raw)) {
    try {
      $reader = New-Object System.IO.StreamReader([Console]::OpenStandardInput(), [System.Text.Encoding]::ASCII, $false)
      $raw = $reader.ReadToEnd()
      $reader.Close()
    } catch { $raw = '' }
  }
  if ([string]::IsNullOrWhiteSpace($raw)) { return $null }
  $text = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($raw.Trim()))
  return ($text | ConvertFrom-Json)
}

function Get-HiveKey([string]$hive, [string]$view) {
  $h = if ($hive -eq 'HKCU') { [Microsoft.Win32.RegistryHive]::CurrentUser } else { [Microsoft.Win32.RegistryHive]::LocalMachine }
  $v = if ($view -eq '32') { [Microsoft.Win32.RegistryView]::Registry32 } else { [Microsoft.Win32.RegistryView]::Registry64 }
  return [Microsoft.Win32.RegistryKey]::OpenBaseKey($h, $v)
}

function Find-RegValueName($key, [string]$name) {
  if ($null -eq $key) { return $null }
  foreach ($n in $key.GetValueNames()) {
    if ($n -ieq $name) { return $n }
  }
  return $null
}

function Get-StartupDir([string]$sourceId) {
  $key = if ($sourceId -eq 'startup-common') { 'CommonStartup' } else { 'Startup' }
  $dir = ''
  try { $dir = [Environment]::GetFolderPath($key) } catch { }
  if ([string]::IsNullOrWhiteSpace($dir)) {
    if ($sourceId -eq 'startup-common') { $dir = Join-Path $env:ProgramData 'Microsoft\Windows\Start Menu\Programs\Startup' }
    else { $dir = Join-Path $env:APPDATA 'Microsoft\Windows\Start Menu\Programs\Startup' }
  }
  return $dir
}

function Read-KeyValues([string]$hive, [string]$view, [string]$path) {
  $out = New-Object System.Collections.ArrayList
  $base = Get-HiveKey $hive $view
  $key = $null
  try {
    $key = $base.OpenSubKey($path, $false)
    if ($null -eq $key) { return $out }
    foreach ($n in $key.GetValueNames()) {
      if ([string]::IsNullOrEmpty($n)) { continue }
      $v = $key.GetValue($n, $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
      $kind = $key.GetValueKind($n).ToString()
      if ($kind -eq 'Binary' -and $v -is [byte[]]) { $v = [Convert]::ToBase64String($v) }
      elseif ($v -is [array]) { $v = ($v -join "`n") }
      [void]$out.Add([ordered]@{ name = $n; value = [string]$v; kind = $kind })
    }
  } finally {
    if ($key) { $key.Close() }
    $base.Close()
  }
  return $out
}

function Get-SingleValue([string]$hive, [string]$view, [string]$path, [string]$name) {
  $base = Get-HiveKey $hive $view
  $key = $null
  try {
    $key = $base.OpenSubKey($path, $false)
    if ($null -eq $key) { return $null }
    $match = Find-RegValueName $key $name
    if ($null -eq $match) { return $null }
    $v = $key.GetValue($match, $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
    $kind = $key.GetValueKind($match).ToString()
    if ($kind -eq 'Binary' -and $v -is [byte[]]) { $v = [Convert]::ToBase64String($v) }
    elseif ($v -is [array]) { $v = ($v -join "`n") }
    return [ordered]@{ name = $match; value = [string]$v; kind = $kind }
  } finally {
    if ($key) { $key.Close() }
    $base.Close()
  }
}

function Set-KeyValue([string]$hive, [string]$view, [string]$path, [string]$name, [string]$value, [string]$kind) {
  $base = Get-HiveKey $hive $view
  $key = $null
  try {
    $key = $base.CreateSubKey($path)
    if ($kind -eq 'ExpandString') {
      $key.SetValue($name, $value, [Microsoft.Win32.RegistryValueKind]::ExpandString)
    } elseif ($kind -eq 'MultiString') {
      $key.SetValue($name, [string[]]($value -split "`n"), [Microsoft.Win32.RegistryValueKind]::MultiString)
    } elseif ($kind -eq 'Binary') {
      $key.SetValue($name, [Convert]::FromBase64String($value), [Microsoft.Win32.RegistryValueKind]::Binary)
    } elseif ($kind -eq 'DWord') {
      $key.SetValue($name, [int32]$value, [Microsoft.Win32.RegistryValueKind]::DWord)
    } elseif ($kind -eq 'QWord') {
      $key.SetValue($name, [int64]$value, [Microsoft.Win32.RegistryValueKind]::QWord)
    } else {
      $key.SetValue($name, $value, [Microsoft.Win32.RegistryValueKind]::String)
    }
  } finally {
    if ($key) { $key.Close() }
    $base.Close()
  }
}

function Remove-KeyValue([string]$hive, [string]$view, [string]$path, [string]$name) {
  $base = Get-HiveKey $hive $view
  $key = $null
  try {
    $key = $base.OpenSubKey($path, $true)
    if ($null -eq $key) { throw (New-Object System.IO.FileNotFoundException 'registry key not found') }
    $match = Find-RegValueName $key $name
    if ($null -eq $match) { throw (New-Object System.IO.FileNotFoundException ('value not found: ' + $name)) }
    $key.DeleteValue($match, $false)
  } finally {
    if ($key) { $key.Close() }
    $base.Close()
  }
}

# ---- StartupApproved：12 字节 REG_BINARY = int32 状态 + 8 字节 UTC FILETIME。
#      首字节最低位：偶数=启用，奇数=禁用；写入时保留其它位（0x04/0x08 等）。
function Set-ApprovalValue([string]$sourceId, [string]$name, [bool]$enabled) {
  if (-not $Sources.Contains($sourceId) -or $null -eq $Sources[$sourceId].Approval) { throw ('source has no approval key: ' + $sourceId) }
  $ap = $Sources[$sourceId].Approval
  $base = Get-HiveKey $ap.Hive '64'
  $key = $null
  try {
    $key = $base.CreateSubKey($SA_PATH + '\' + $ap.Sub)
    if ($null -eq $key) { throw 'cannot open StartupApproved key' }
    $existingName = Find-RegValueName $key $name
    $targetName = if ($null -ne $existingName) { $existingName } else { $name }
    $existing = $null
    if ($null -ne $existingName) { $existing = $key.GetValue($existingName) }
    $type = 0x02
    if ($existing -is [byte[]] -and $existing.Length -ge 4) { $type = [BitConverter]::ToInt32($existing, 0) }
    if ($enabled) {
      $newType = $type -band (-bnot 1)
      $ft = [int64]0
    } else {
      $newType = $type -bor 1
      $ft = [DateTime]::UtcNow.ToFileTimeUtc()
    }
    $blob = New-Object byte[] 12
    [BitConverter]::GetBytes([int32]$newType).CopyTo($blob, 0)
    [BitConverter]::GetBytes([int64]$ft).CopyTo($blob, 4)
    $key.SetValue($targetName, $blob, [Microsoft.Win32.RegistryValueKind]::Binary)
    $check = [byte[]]$key.GetValue($targetName)
    if ($null -eq $check -or $check.Length -lt 1 -or ((($check[0] -band 1) -ne 0) -eq $enabled)) {
      throw 'StartupApproved read-back mismatch'
    }
  } finally {
    if ($key) { $key.Close() }
    $base.Close()
  }
}

function Remove-ApprovalValue([string]$sourceId, [string]$name) {
  if (-not $Sources.Contains($sourceId) -or $null -eq $Sources[$sourceId].Approval) { return }
  $ap = $Sources[$sourceId].Approval
  $base = Get-HiveKey $ap.Hive '64'
  $key = $null
  try {
    $key = $base.OpenSubKey($SA_PATH + '\' + $ap.Sub, $true)
    if ($key) {
      $existingName = Find-RegValueName $key $name
      if ($null -ne $existingName) { $key.DeleteValue($existingName, $false) }
    }
  } finally {
    if ($key) { $key.Close() }
    $base.Close()
  }
}

function Emit-ApprovalRows([string]$sourceId) {
  $ap = $Sources[$sourceId].Approval
  $base = Get-HiveKey $ap.Hive '64'
  $key = $null
  try {
    $key = $base.OpenSubKey($SA_PATH + '\' + $ap.Sub, $false)
    if ($null -eq $key) { return }
    foreach ($n in $key.GetValueNames()) {
      if ([string]::IsNullOrEmpty($n)) { continue }
      try {
        if ($key.GetValueKind($n) -ne [Microsoft.Win32.RegistryValueKind]::Binary) { continue }
        $b = [byte[]]$key.GetValue($n, $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
        if ($null -eq $b -or $b.Length -lt 1) { continue }
        Out-Line ('A' + "`t" + $sourceId + "`t" + (To-B64 $n) + "`t" + [Convert]::ToBase64String($b))
      } catch { }
    }
  } finally {
    if ($key) { $key.Close() }
    $base.Close()
  }
}

# ---- 禁用区（RunOnce 的移动存储 + 旧版遗留的 Run 值）
function Encode-Token([string]$json) {
  return [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes($json)).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

function Decode-Token([string]$token) {
  $t = $token.Replace('-', '+').Replace('_', '/')
  switch ($t.Length % 4) { 2 { $t += '==' } 3 { $t += '=' } }
  $json = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($t))
  return ($json | ConvertFrom-Json)
}

function Get-StoreHive([string]$sourceId) {
  if ($sourceId -eq 'hklm-runonce' -or $sourceId -eq 'hklm-runonce32') { return 'HKLM' }
  return 'HKCU'
}

# 同时读 HKCU 与 HKLM 两个禁用区：HKCU 存当前用户 RunOnce 与旧版遗留项；HKLM 存系统级 RunOnce（跨用户可见、需管理员）
function Read-StoreTokens {
  $out = New-Object System.Collections.ArrayList
  foreach ($hive in @('HKCU', 'HKLM')) {
    $base = $null; $key = $null
    try {
      $base = Get-HiveKey $hive '64'
      $key = $base.OpenSubKey($STORE_PATH, $false)
      if ($null -ne $key) {
        foreach ($n in $key.GetValueNames()) {
          try {
            $v = [string]$key.GetValue($n, $null, [Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames)
            [void]$out.Add(@{ hive = $hive; token = $n; value = $v })
          } catch { }
        }
      }
    } catch { } finally {
      if ($key) { $key.Close() }
      if ($base) { $base.Close() }
    }
  }
  return $out
}

function Set-StoreToken([string]$hive, [string]$token, [string]$value) {
  Set-KeyValue $hive '64' $STORE_PATH $token $value 'String'
}

function Remove-StoreTokenByHive([string]$hive, [string]$token) {
  Remove-KeyValue $hive '64' $STORE_PATH $token
}

# 删除某个 sourceId+name 的所有禁用区记录（避免改类型/改大小写后留下重复 token）
function Remove-StoreTokensFor([string]$sourceId, [string]$name) {
  foreach ($d in @(Read-StoreTokens)) {
    try {
      $m = Decode-Token $d.token
      if ([string]$m.sourceId -ieq $sourceId -and [string]$m.name -ieq $name) {
        try { Remove-StoreTokenByHive $d.hive $d.token } catch { }
      }
    } catch { }
  }
}

# ---- 计划任务：列出“有已启用登录触发器或开机触发器”的任务（任务被禁用时触发器 Enabled 仍为 True，所以禁用项也保留在列表里）
function Emit-TaskRows {
  if (-not (Get-Command Get-ScheduledTask -ErrorAction SilentlyContinue)) {
    try { Import-Module ScheduledTasks -ErrorAction Stop } catch { throw '计划任务模块（ScheduledTasks）不可用' }
  }
  $tasks = @(Get-ScheduledTask -ErrorAction Stop)
  foreach ($t in $tasks) {
    try {
      $trigs = @($t.Triggers) | Where-Object { $null -ne $_ }
      $logon = @($trigs | Where-Object { $null -ne $_.CimClass -and [string]$_.CimClass.CimClassName -eq 'MSFT_TaskLogonTrigger' })
      $boot = @($trigs | Where-Object { $null -ne $_.CimClass -and [string]$_.CimClass.CimClassName -eq 'MSFT_TaskBootTrigger' })
      $activeLogon = @($logon | Where-Object { $null -eq $_.Enabled -or [bool]$_.Enabled })
      $activeBoot = @($boot | Where-Object { $null -eq $_.Enabled -or [bool]$_.Enabled })
      $xmlLogon = $false
      $xmlBoot = $false
      if ($activeLogon.Count -eq 0 -and $activeBoot.Count -eq 0) {
        # 个别系统任务的触发器只以基类 MSFT_TaskTrigger 暴露，此时从任务 XML 里识别登录 / 开机触发器
        $hasBase = @($trigs | Where-Object { $null -ne $_.CimClass -and [string]$_.CimClass.CimClassName -eq 'MSFT_TaskTrigger' }).Count -gt 0
        if ($hasBase) {
          try {
            $xml = [string](Export-ScheduledTask -TaskPath $t.TaskPath -TaskName $t.TaskName -ErrorAction Stop)
            if ($xml -match '(?s)<LogonTrigger\b[^>]*/>') {
              $xmlLogon = $true
            } elseif ($xml -match '(?s)<LogonTrigger\b.*?</LogonTrigger>') {
              if ($Matches[0] -notmatch '(?s)<Enabled>\s*false\s*</Enabled>') { $xmlLogon = $true }
            }
            if ($xml -match '(?s)<BootTrigger\b[^>]*/>') {
              $xmlBoot = $true
            } elseif ($xml -match '(?s)<BootTrigger\b.*?</BootTrigger>') {
              if ($Matches[0] -notmatch '(?s)<Enabled>\s*false\s*</Enabled>') { $xmlBoot = $true }
            }
          } catch { }
        }
      }
      $hasLogon = $activeLogon.Count -gt 0 -or $xmlLogon
      $hasBoot = $activeBoot.Count -gt 0 -or $xmlBoot
      if (-not $hasLogon -and -not $hasBoot) { continue }

      $other = @()
      foreach ($tr in @($trigs)) {
        if ($null -eq $tr -or $null -eq $tr.CimClass) { continue }
        $cn = [string]$tr.CimClass.CimClassName
        if ($cn -eq 'MSFT_TaskLogonTrigger' -or $cn -eq 'MSFT_TaskBootTrigger') { continue }
        $tk = ($cn -replace '^MSFT_Task', '') -replace 'Trigger$', ''
        if ([string]::IsNullOrWhiteSpace($tk)) { $tk = 'Other' }
        if ($other -notcontains $tk) { $other += $tk }
      }

      $act = @($t.Actions) | Where-Object { $null -ne $_ } | Select-Object -First 1
      $exec = ''; $targs = ''; $wd = ''; $classId = ''; $comData = ''
      if ($null -ne $act) {
        $acn = ''
        if ($null -ne $act.CimClass) { $acn = [string]$act.CimClass.CimClassName }
        if ($acn -eq 'MSFT_TaskExecAction') {
          $exec = [Environment]::ExpandEnvironmentVariables([string]$act.Execute).Trim()
          while ($exec.Length -ge 2 -and $exec.StartsWith('"') -and $exec.EndsWith('"')) { $exec = $exec.Substring(1, $exec.Length - 2).Trim() }
          $targs = [string]$act.Arguments
          $wd = [string]$act.WorkingDirectory
        } elseif ($acn -eq 'MSFT_TaskComHandlerAction') {
          $classId = [string]$act.ClassId
          $comData = [string]$act.Data
        }
      }

      $users = (@($logon | ForEach-Object { [string]$_.UserId } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Unique) -join ';')
      $delays = (@($logon | ForEach-Object { [string]$_.Delay } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Unique) -join ';')
      $bootDelays = (@($boot | ForEach-Object { [string]$_.Delay } | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Unique) -join ';')
      $enabled = $true; $hidden = $false
      if ($null -ne $t.Settings) { $enabled = [bool]$t.Settings.Enabled; $hidden = [bool]$t.Settings.Hidden }
      $secUser = ''; $runLevel = ''; $logonType = ''
      if ($null -ne $t.Principal) {
        $secUser = [string]$t.Principal.UserId
        $runLevel = [string]$t.Principal.RunLevel
        $logonType = [string]$t.Principal.LogonType
      }
      $author = [string]$t.Author
      if ($author -like '$(@*') { $author = '' }
      $desc = [string]$t.Description
      if ($desc -like '$(@*') { $desc = '' }
      $stateInt = 0
      try { $stateInt = [int]$t.State } catch { $stateInt = 0 }

      Out-Line ('T' + "`t" + (To-B64 ([string]$t.TaskPath)) + "`t" + (To-B64 ([string]$t.TaskName)) + "`t" +
        $(if ($enabled) { '1' } else { '0' }) + "`t" + (To-B64 $exec) + "`t" + (To-B64 $targs) + "`t" + (To-B64 $wd) + "`t" +
        (To-B64 $users) + "`t" + (To-B64 $delays) + "`t" + $(if ($hidden) { '1' } else { '0' }) + "`t" +
        (To-B64 ($other -join ';')) + "`t" + (To-B64 $author) + "`t" + (To-B64 $desc) + "`t" + (To-B64 $runLevel) + "`t" +
        (To-B64 $logonType) + "`t" + (To-B64 $classId) + "`t" + (To-B64 $comData) + "`t" + (To-B64 $secUser) + "`t" + $stateInt +
        "`t" + $(if ($hasLogon) { '1' } else { '0' }) + "`t" + $(if ($hasBoot) { '1' } else { '0' }) + "`t" + (To-B64 $bootDelays))
    } catch {
      try {
        Out-Line ('E' + "`t" + 'task' + "`t" + (To-B64 ('任务 ' + [string]$t.TaskPath + [string]$t.TaskName + ' 读取失败：' + [string]$_.Exception.Message)))
      } catch { }
    }
  }
}

# ---- 高 DPI 图标提取：IShellItemImageFactory 直接向 Shell 要 size×size 的位图（保留 alpha），
#      Shell 返回预乘 alpha 的 BGRA DIB，这里解预乘后存成 PNG；失败才回退 32×32 ExtractAssociatedIcon。
$IconCode = @'
using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;

public static class LgIconGrab {
    [StructLayout(LayoutKind.Sequential)]
    struct SIZE { public int cx; public int cy; }

    [ComImport, Guid("bcc18b79-ba16-442f-80c4-8a59c30c463b"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IShellItemImageFactory {
        [PreserveSig] int GetImage(SIZE size, int flags, out IntPtr phbm);
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = false)]
    static extern IShellItemImageFactory SHCreateItemFromParsingName(string path, IntPtr pbc, ref Guid riid);

    [DllImport("gdi32.dll")] static extern int GetObject(IntPtr h, int c, out BITMAP b);
    [DllImport("gdi32.dll")] static extern bool DeleteObject(IntPtr h);
    [DllImport("user32.dll")] static extern IntPtr GetDC(IntPtr h);
    [DllImport("user32.dll")] static extern int ReleaseDC(IntPtr h, IntPtr hdc);
    [DllImport("gdi32.dll")] static extern int GetDIBits(IntPtr hdc, IntPtr hbm, uint start, uint lines, byte[] bits, ref BITMAPINFO bmi, uint usage);

    [StructLayout(LayoutKind.Sequential)]
    struct BITMAP { public int bmType; public int bmWidth; public int bmHeight; public int bmWidthBytes; public short bmPlanes; public short bmBitsPixel; public IntPtr bmBits; }

    [StructLayout(LayoutKind.Sequential)]
    struct BITMAPINFOHEADER {
        public int biSize; public int biWidth; public int biHeight; public short biPlanes; public short biBitCount;
        public int biCompression; public int biSizeImage; public int biXPelsPerMeter; public int biYPelsPerMeter; public int biClrUsed; public int biClrImportant;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct BITMAPINFO { public BITMAPINFOHEADER bmiHeader; public uint bmiColors; }

    public static byte[] GetPng(string path, int size) {
        Guid riid = new Guid("bcc18b79-ba16-442f-80c4-8a59c30c463b");
        IShellItemImageFactory factory = SHCreateItemFromParsingName(path, IntPtr.Zero, ref riid);
        IntPtr hbm;
        SIZE s; s.cx = size; s.cy = size;
        int hr = factory.GetImage(s, 0x4, out hbm);   // SIIGBF_ICONONLY = 0x4
        if (hr != 0 || hbm == IntPtr.Zero) return null;
        try {
            BITMAP bm;
            GetObject(hbm, Marshal.SizeOf(typeof(BITMAP)), out bm);
            int w = bm.bmWidth;
            int h = Math.Abs(bm.bmHeight);
            BITMAPINFO bmi = new BITMAPINFO();
            bmi.bmiHeader.biSize = Marshal.SizeOf(typeof(BITMAPINFOHEADER));
            bmi.bmiHeader.biWidth = w;
            bmi.bmiHeader.biHeight = -h;
            bmi.bmiHeader.biPlanes = 1;
            bmi.bmiHeader.biBitCount = 32;
            bmi.bmiHeader.biCompression = 0;
            byte[] bits = new byte[w * h * 4];
            IntPtr hdc = GetDC(IntPtr.Zero);
            GetDIBits(hdc, hbm, 0, (uint)h, bits, ref bmi, 0);
            ReleaseDC(IntPtr.Zero, hdc);
            for (int i = 0; i < bits.Length; i += 4) {
                int a = bits[i + 3];
                if (a > 0 && a < 255) {
                    bits[i] = (byte)Math.Min(255, bits[i] * 255 / a);
                    bits[i + 1] = (byte)Math.Min(255, bits[i + 1] * 255 / a);
                    bits[i + 2] = (byte)Math.Min(255, bits[i + 2] * 255 / a);
                }
            }
            using (Bitmap bmp = new Bitmap(w, h, PixelFormat.Format32bppArgb)) {
                BitmapData data = bmp.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
                Marshal.Copy(bits, 0, data.Scan0, bits.Length);
                bmp.UnlockBits(data);
                using (MemoryStream ms = new MemoryStream()) {
                    bmp.Save(ms, ImageFormat.Png);
                    return ms.ToArray();
                }
            }
        } finally { DeleteObject(hbm); }
    }
}
'@

# ---- 在资源管理器中定位文件（SHOpenFolderAndSelectItems；路径走 base64 payload，空格/中文/逗号都安全）
$RevealCode = @'
using System;
using System.Runtime.InteropServices;

public static class LgReveal {
    [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = true)]
    private static extern int SHParseDisplayName(string pszName, IntPtr pbc, out IntPtr ppidl, uint sfgaoIn, out uint psfgaoOut);

    [DllImport("shell32.dll", PreserveSig = true)]
    private static extern int SHOpenFolderAndSelectItems(IntPtr pidlFolder, uint cidl, IntPtr apidl, uint dwFlags);

    [DllImport("shell32.dll")]
    private static extern void ILFree(IntPtr pidl);

    [DllImport("ole32.dll")]
    private static extern int CoInitializeEx(IntPtr pvReserved, uint dwCoInit);

    [DllImport("ole32.dll")]
    private static extern void CoUninitialize();

    public static int Show(string path) {
        int init = CoInitializeEx(IntPtr.Zero, 0x2);
        bool uninit = init >= 0;
        IntPtr pidl = IntPtr.Zero;
        try {
            uint attrs;
            int hr = SHParseDisplayName(path, IntPtr.Zero, out pidl, 0, out attrs);
            if (hr < 0) return hr;
            if (pidl == IntPtr.Zero) return -2147467259;
            return SHOpenFolderAndSelectItems(pidl, 0, IntPtr.Zero, 0);
        } finally {
            if (pidl != IntPtr.Zero) ILFree(pidl);
            if (uninit) CoUninitialize();
        }
    }
}
'@

# ---- 原生文件选择框（WinForms OpenFileDialog 在 PS 5.1 上自动升级为 IFileOpenDialog；按 PID 找 Compose 主窗口作 owner）
$PickerCode = @'
using System;
using System.Runtime.InteropServices;
using System.Windows.Forms;

public sealed class LgOwnerWindow : IWin32Window {
    private readonly IntPtr _h;
    public LgOwnerWindow(IntPtr h) { _h = h; }
    public IntPtr Handle { get { return _h; } }
}

public static class LgWinSearch {
    private delegate bool EnumWindowsProc(IntPtr hWnd, IntPtr lParam);
    [DllImport("user32.dll")] private static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lParam);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr hWnd, out uint pid);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr hWnd);
    [DllImport("user32.dll")] private static extern bool GetWindowRect(IntPtr hWnd, out RECT r);
    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [StructLayout(LayoutKind.Sequential)] private struct RECT { public int L, T, R, B; }

    public static IntPtr FindMainWindow(uint ownerPid) {
        IntPtr best = IntPtr.Zero; long bestArea = -1;
        EnumWindows((h, l) => {
            uint wp; GetWindowThreadProcessId(h, out wp);
            if (wp == ownerPid && IsWindowVisible(h)) {
                RECT r; GetWindowRect(h, out r);
                long area = (long)(r.R - r.L) * (r.B - r.T);
                if (area > bestArea) { bestArea = area; best = h; }
            }
            return true;
        }, IntPtr.Zero);
        if (best != IntPtr.Zero) return best;
        IntPtr fg = GetForegroundWindow();
        uint fgPid; GetWindowThreadProcessId(fg, out fgPid);
        return fgPid == ownerPid ? fg : IntPtr.Zero;
    }
}
'@

function Get-IconPngBase64([string]$path, [int]$size = 96) {
  if ([string]::IsNullOrWhiteSpace($path) -or -not (Test-Path -LiteralPath $path)) { return '' }
  try {
    if (-not $script:IconGrabLoaded) {
      Add-Type -TypeDefinition $IconCode -ReferencedAssemblies 'System.dll', 'System.Core.dll', 'System.Drawing.dll'
      $script:IconGrabLoaded = $true
    }
    $bytes = [LgIconGrab]::GetPng($path, $size)
    if ($null -ne $bytes -and $bytes.Length -gt 0) {
      return [Convert]::ToBase64String($bytes)
    }
  } catch {}
  try {
    Add-Type -AssemblyName System.Drawing
    $icon = [System.Drawing.Icon]::ExtractAssociatedIcon($path)
    if ($null -ne $icon) {
      $bmp = $icon.ToBitmap()
      $ms = New-Object System.IO.MemoryStream
      $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png)
      $b64 = [Convert]::ToBase64String($ms.ToArray())
      $bmp.Dispose(); $ms.Dispose()
      return $b64
    }
  } catch {}
  return ''
}

function Quote-Arg([string]$a) {
  if ($null -eq $a -or $a.Length -eq 0) { return '""' }
  $s = $a -replace '(\\*)"', '$1$1\"'
  $s = $s -replace '(\\+)$', '$1$1'
  return '"' + $s + '"'
}

function Get-ErrorCode($ex) {
  $e = $ex
  while ($null -ne $e) {
    if ($e -is [System.UnauthorizedAccessException] -or $e -is [System.Security.SecurityException]) { return 'NEED_ADMIN' }
    if ($e -is [System.IO.FileNotFoundException] -or $e -is [System.IO.DirectoryNotFoundException]) { return 'NOT_FOUND' }
    $e = $e.InnerException
  }
  $msg = [string]$ex.Message
  if ($msg -match 'Access is denied|拒绝访问|not allowed|不允许|UnauthorizedAccess|0x80070005') { return 'NEED_ADMIN' }
  if ($msg -match 'not found|0x80070002') { return 'NOT_FOUND' }
  return $null
}

try {
  if ($script:LangMode -ne 'FullLanguage') {
    Out-Line 'CLM'
    exit 0
  }

  switch ($Action) {
    'list' {
      $id = [Security.Principal.WindowsIdentity]::GetCurrent()
      $isElevated = ([Security.Principal.WindowsPrincipal]$id).IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)
      $is64 = [Environment]::Is64BitOperatingSystem
      $build = [Environment]::OSVersion.Version.Build
      $dirUser = Get-StartupDir 'startup-user'
      $dirCommon = Get-StartupDir 'startup-common'
      Out-Line ('I' + "`t" + $(if ($isElevated) { '1' } else { '0' }) + "`t" + (To-B64 ([string]$id.Name)) + "`t" +
        $(if ($is64) { '1' } else { '0' }) + "`t" + $build + "`t" + (To-B64 $script:LangMode) + "`t" + (To-B64 $dirUser) + "`t" + (To-B64 $dirCommon))

      foreach ($sid in @($Sources.Keys)) {
        $src = $Sources[$sid]
        if ($src.View -eq '32' -and -not $is64) { continue }
        if ($null -ne $src.Path) {
          try {
            foreach ($e in @(Read-KeyValues $src.Hive $src.View $src.Path)) {
              Out-Line ('S' + "`t" + $sid + "`t" + (To-B64 $e.name) + "`t" + (To-B64 $e.value) + "`t" + $e.kind)
            }
          } catch {
            Out-Line ('E' + "`t" + $sid + "`t" + (To-B64 $_.Exception.Message))
          }
        }
        if ($null -ne $src.Approval) {
          try { Emit-ApprovalRows $sid } catch { Out-Line ('E' + "`t" + $sid + "`t" + (To-B64 $_.Exception.Message)) }
        }
      }

      try {
        foreach ($d in @(Read-StoreTokens)) {
          Out-Line ('D' + "`t" + $d.token + "`t" + (To-B64 $d.value))
        }
      } catch {
        Out-Line ('E' + "`t" + 'store' + "`t" + (To-B64 $_.Exception.Message))
      }

      try { Emit-TaskRows } catch { Out-Line ('E' + "`t" + 'task' + "`t" + (To-B64 $_.Exception.Message)) }

      Out-Line 'DONE'
    }

    'setApproval' {
      $p = Read-Payload
      $sid = [string]$p.sourceId
      $name = [string]$p.name
      if ([string]::IsNullOrWhiteSpace($name)) { throw '名称为空' }
      if (-not $Sources.Contains($sid) -or $null -eq $Sources[$sid].Approval) { throw ('未知的审批来源: ' + $sid) }
      Set-ApprovalValue $sid $name (([string]$p.enabled) -eq '1')
      Out-Line 'OK'
    }

    'deleteApproval' {
      $p = Read-Payload
      Remove-ApprovalValue ([string]$p.sourceId) ([string]$p.name)
      Out-Line 'OK'
    }

    'removeReg' {
      $p = Read-Payload
      $sid = [string]$p.sourceId
      $name = [string]$p.name
      if (-not $Sources.Contains($sid) -or $null -eq $Sources[$sid].Path) { throw ('未知的注册表来源: ' + $sid) }
      $src = $Sources[$sid]
      Remove-KeyValue $src.Hive $src.View $src.Path $name
      if ($null -ne $src.Approval) { try { Remove-ApprovalValue $sid $name } catch { } }
      try { Remove-StoreTokensFor $sid $name } catch { }
      Out-Line 'OK'
    }

    'disableRunOnce' {
      $p = Read-Payload
      $sid = [string]$p.sourceId
      $name = [string]$p.name
      if (-not $Sources.Contains($sid) -or $Sources[$sid].Kind -ne 'RunOnce') { throw ('未知的 RunOnce 来源: ' + $sid) }
      $src = $Sources[$sid]
      $cur = Get-SingleValue $src.Hive $src.View $src.Path $name
      if ($null -eq $cur) { throw (New-Object System.IO.FileNotFoundException ('value not found: ' + $name)) }
      $meta = [ordered]@{ sourceId = $sid; name = $cur.name; kind = $cur.kind } | ConvertTo-Json -Compress
      $token = Encode-Token $meta
      $storeHive = Get-StoreHive $sid
      Remove-StoreTokensFor $sid $cur.name
      Set-StoreToken $storeHive $token $cur.value
      try {
        Remove-KeyValue $src.Hive $src.View $src.Path $cur.name
      } catch {
        try { Remove-StoreTokenByHive $storeHive $token } catch { }
        throw
      }
      Out-Line ('OK' + "`t" + $token)
    }

    'enableRunOnce' {
      $p = Read-Payload
      $sid = [string]$p.sourceId
      $name = [string]$p.name
      $wantToken = [string]$p.token
      $found = $null
      foreach ($d in @(Read-StoreTokens)) {
        try {
          if (-not [string]::IsNullOrWhiteSpace($wantToken)) {
            if ($d.token -ne $wantToken) { continue }
            $meta = Decode-Token $d.token
            $found = @{ hive = $d.hive; token = $d.token; meta = $meta; value = $d.value }
            break
          } else {
            $meta = Decode-Token $d.token
            if ([string]$meta.sourceId -ieq $sid -and [string]$meta.name -ieq $name) {
              $found = @{ hive = $d.hive; token = $d.token; meta = $meta; value = $d.value }
              break
            }
          }
        } catch { }
      }
      if ($null -eq $found) { throw (New-Object System.IO.FileNotFoundException 'disabled entry not found') }
      $meta = $found.meta
      $rsid = [string]$meta.sourceId
      $rname = [string]$meta.name
      if (-not $Sources.Contains($rsid) -or $null -eq $Sources[$rsid].Path) { throw ('unknown source: ' + $rsid) }
      $src = $Sources[$rsid]
      $existing = Get-SingleValue $src.Hive $src.View $src.Path $rname
      if ($null -ne $existing) { throw ('exists: ' + $rname) }
      $kind = if ($meta.kind) { [string]$meta.kind } else { 'String' }
      Set-KeyValue $src.Hive $src.View $src.Path $rname $found.value $kind
      try { Remove-StoreTokenByHive $found.hive $found.token } catch { }
      if ($null -ne $src.Approval) { try { Set-ApprovalValue $rsid $rname $true } catch { } }
      Out-Line 'OK'
    }

    'deleteDisabled' {
      $p = Read-Payload
      $token = [string]$p.token
      if ([string]::IsNullOrWhiteSpace($token)) { throw '缺少禁用区记录标识' }
      $found = $null
      foreach ($d in @(Read-StoreTokens)) { if ($d.token -eq $token) { $found = $d; break } }
      if ($null -eq $found) { throw (New-Object System.IO.FileNotFoundException 'disabled entry not found') }
      Remove-StoreTokenByHive $found.hive $found.token
      Out-Line 'OK'
    }

    'add' {
      $p = Read-Payload
      $name = ([string]$p.name).Trim()
      $value = ([string]$p.value).Trim()
      if ([string]::IsNullOrWhiteSpace($name)) { throw '请输入启动项名称' }
      if ([string]::IsNullOrWhiteSpace($value)) { throw '请输入要执行的命令或程序路径' }
      $src = $Sources['hkcu-run']
      $existing = Get-SingleValue $src.Hive $src.View $src.Path $name
      if ($null -ne $existing) { throw ('exists: ' + $name) }
      $storeConflict = $false
      foreach ($d in @(Read-StoreTokens)) {
        try {
          $m = Decode-Token $d.token
          if ([string]$m.sourceId -ieq 'hkcu-run' -and [string]$m.name -ieq $name) { $storeConflict = $true; break }
        } catch { }
      }
      if ($storeConflict) { throw ('exists_store: ' + $name) }
      Set-KeyValue $src.Hive $src.View $src.Path $name $value 'String'
      try { Set-ApprovalValue 'hkcu-run' $name $true } catch { }
      Out-Line 'OK'
    }

    'setTaskEnabled' {
      $p = Read-Payload
      $path = [string]$p.path
      $name = [string]$p.name
      $enable = ([string]$p.enabled) -eq '1'
      $all = @()
      try {
        $all = @(Get-ScheduledTask -ErrorAction Stop)
      } catch {
        $fqid = [string]$_.FullyQualifiedErrorId
        $cat = [string]$_.CategoryInfo.Category
        $emsg = [string]$_.Exception.Message
        if ($fqid -match '0x80070005' -or $cat -eq 'PermissionDenied' -or $emsg -match 'Access is denied|拒绝访问|0x80070005') {
          Out-Line ('ERR' + "`t" + 'NEED_ADMIN' + "`t" + (To-B64 $emsg))
        } else {
          throw
        }
      }
      if ($null -ne $all -and $all.Count -gt 0) {
        $t = $null
        foreach ($x in $all) { if ($x.TaskPath -eq $path -and $x.TaskName -eq $name) { $t = $x; break } }
        if ($null -eq $t) { throw (New-Object System.IO.FileNotFoundException 'task not found') }
        try {
          if ($enable) { $null = $t | Enable-ScheduledTask -ErrorAction Stop } else { $null = $t | Disable-ScheduledTask -ErrorAction Stop }
          # Enable-/Disable-ScheduledTask 返回的对象不一定反映新状态（实测提权后 Enable 返回的 Settings.Enabled 仍是 False），
          # 所以回读必须重新查询任务计划程序；服务端生效可能有短暂延迟，做几次短重试。
          $verified = $false
          for ($i = 0; $i -lt 12; $i++) {
            $fresh = $null
            foreach ($x in @(Get-ScheduledTask -ErrorAction Stop)) { if ($x.TaskPath -eq $path -and $x.TaskName -eq $name) { $fresh = $x; break } }
            if ($null -ne $fresh -and $null -ne $fresh.Settings -and [bool]$fresh.Settings.Enabled -eq $enable) { $verified = $true; break }
            Start-Sleep -Milliseconds 100
          }
          if (-not $verified) { throw ('任务状态回读不一致（期望 enabled=' + $enable + '）') }
          Out-Line 'OK'
        } catch {
          $fqid = [string]$_.FullyQualifiedErrorId
          $cat = [string]$_.CategoryInfo.Category
          $emsg = [string]$_.Exception.Message
          if ($fqid -match '0x80070005' -or $cat -eq 'PermissionDenied' -or $emsg -match 'Access is denied|拒绝访问|0x80070005') {
            Out-Line ('ERR' + "`t" + 'NEED_ADMIN' + "`t" + (To-B64 $emsg))
          } elseif ($fqid -match '0x80070002' -or $cat -eq 'ObjectNotFound') {
            Out-Line ('ERR' + "`t" + 'NOT_FOUND' + "`t" + (To-B64 $emsg))
          } else {
            throw
          }
        }
      }
    }

    'trash' {
      $p = Read-Payload
      $path = [string]$p.path
      if ([string]::IsNullOrWhiteSpace($path)) { throw '路径为空' }
      if (-not (Test-Path -LiteralPath $path -PathType Leaf)) { throw (New-Object System.IO.FileNotFoundException ('file not found: ' + $path)) }
      $full = [System.IO.Path]::GetFullPath($path)
      $parent = [System.IO.Path]::GetDirectoryName($full).TrimEnd('\')
      $allowed = @()
      foreach ($d in @((Get-StartupDir 'startup-user'), (Get-StartupDir 'startup-common'), (Join-Path $env:APPDATA 'LiquidGlassStartup\Disabled'))) {
        if (-not [string]::IsNullOrWhiteSpace($d)) { $allowed += [System.IO.Path]::GetFullPath($d).TrimEnd('\') }
      }
      if ($allowed -notcontains $parent) { throw '拒绝删除启动文件夹之外的文件' }
      Add-Type -AssemblyName Microsoft.VisualBasic
      [Microsoft.VisualBasic.FileIO.FileSystem]::DeleteFile($full, 'OnlyErrorDialogs', 'SendToRecycleBin')
      Out-Line 'OK'
    }

    'reveal' {
      $p = Read-Payload
      $path = [string]$p.path
      if ([string]::IsNullOrWhiteSpace($path)) { throw '路径为空' }
      if (-not (Test-Path -LiteralPath $path)) { throw (New-Object System.IO.FileNotFoundException ('找不到文件: ' + $path)) }
      if (-not $script:RevealLoaded) {
        Add-Type -TypeDefinition $RevealCode -Language CSharp
        $script:RevealLoaded = $true
      }
      $hr = [LgReveal]::Show($path)
      if ($hr -lt 0) { throw ("SHOpenFolderAndSelectItems 0x{0:X8}" -f $hr) }
      Out-Line 'OK'
    }

    'open' {
      $p = Read-Payload
      $target = [string]$p.target
      if ([string]::IsNullOrWhiteSpace($target)) { throw '路径为空' }
      if ($target -match '[\\/]') {
        if (-not (Test-Path -LiteralPath $target -PathType Container)) { throw (New-Object System.IO.FileNotFoundException ('找不到文件夹: ' + $target)) }
      }
      $psi = New-Object System.Diagnostics.ProcessStartInfo
      $psi.FileName = $target
      $psi.UseShellExecute = $true
      $psi.Verb = 'open'
      [void][System.Diagnostics.Process]::Start($psi)
      Out-Line 'OK'
    }

    'pickFile' {
      $p = Read-Payload
      Add-Type -AssemblyName System.Windows.Forms
      if (-not $script:PickerLoaded) {
        Add-Type -TypeDefinition $PickerCode -ReferencedAssemblies @([System.Windows.Forms.Form].Assembly.Location) -Language CSharp
        $script:PickerLoaded = $true
      }
      $ownerPid = [uint32]([string]$p.ownerPid)
      $owner = New-Object LgOwnerWindow -ArgumentList ([LgWinSearch]::FindMainWindow($ownerPid))
      $dlg = New-Object System.Windows.Forms.OpenFileDialog
      try {
        $dlg.Title = if (-not [string]::IsNullOrWhiteSpace([string]$p.title)) { [string]$p.title } else { '选择程序' }
        $filter = [string]$p.filter
        if ([string]::IsNullOrWhiteSpace($filter)) {
          $filter = '程序 (*.exe;*.lnk;*.bat;*.cmd;*.vbs;*.url)|*.exe;*.lnk;*.bat;*.cmd;*.vbs;*.url|所有文件 (*.*)|*.*'
        }
        $dlg.Filter = $filter
        $dlg.FilterIndex = 1
        $dlg.CheckFileExists = $true
        $dlg.CheckPathExists = $true
        $dlg.Multiselect = $false
        $dlg.DereferenceLinks = $false
        $dlg.RestoreDirectory = $true
        $init = [string]$p.initialDir
        if (-not [string]::IsNullOrWhiteSpace($init) -and (Test-Path -LiteralPath $init -PathType Container)) { $dlg.InitialDirectory = $init }
        if ($dlg.ShowDialog($owner) -eq [System.Windows.Forms.DialogResult]::OK) {
          Out-Line ('OK' + "`t" + (To-B64 $dlg.FileName))
        } else {
          Out-Line 'OK'
        }
      } finally { $dlg.Dispose() }
    }

    'resolveShortcut' {
      $p = Read-Payload
      $path = [string]$p.path
      if ([string]::IsNullOrWhiteSpace($path) -or -not (Test-Path -LiteralPath $path)) { throw (New-Object System.IO.FileNotFoundException 'shortcut not found') }
      $wsh = New-Object -ComObject WScript.Shell
      $sc = $wsh.CreateShortcut($path)
      $res = [ordered]@{ target = [string]$sc.TargetPath; args = [string]$sc.Arguments; workDir = [string]$sc.WorkingDirectory } | ConvertTo-Json -Compress
      Out-Line ('OK' + "`t" + (To-B64 $res))
    }

    'elevate' {
      $p = Read-Payload
      $argList = @()
      if (-not [string]::IsNullOrWhiteSpace([string]$p.argsB64)) {
        $json = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String([string]$p.argsB64))
        $parsed = $json | ConvertFrom-Json
        foreach ($a in @($parsed)) { $argList += [string]$a }
      }
      $psi = New-Object System.Diagnostics.ProcessStartInfo
      $psi.FileName = [string]$p.exe
      $psi.Arguments = (($argList | ForEach-Object { Quote-Arg $_ }) -join ' ')
      $psi.UseShellExecute = $true
      $psi.Verb = 'runas'
      if (-not [string]::IsNullOrWhiteSpace([string]$p.cwd)) { $psi.WorkingDirectory = [string]$p.cwd }
      if ([string]$p.windowStyle -eq 'Hidden') { $psi.WindowStyle = [System.Diagnostics.ProcessWindowStyle]::Hidden }
      try {
        $proc = [System.Diagnostics.Process]::Start($psi)
        if ($null -eq $proc) { throw 'Process.Start returned null' }
        Out-Line ('OK' + "`t" + $proc.Id)
      } catch {
        $ex = $_.Exception
        while ($null -ne $ex -and -not ($ex -is [System.ComponentModel.Win32Exception])) { $ex = $ex.InnerException }
        if ($ex -is [System.ComponentModel.Win32Exception]) {
          if ($ex.NativeErrorCode -eq 1223) { Out-Line 'CANCELLED' }
          else { throw ('elevation failed (Win32 {0}): {1}' -f $ex.NativeErrorCode, $ex.Message) }
        } else { throw }
      }
    }

    'icons' {
      $p = Read-Payload
      $raw = [System.Text.Encoding]::UTF8.GetString([Convert]::FromBase64String([string]$p.paths))
      foreach ($path in ($raw -split "`n")) {
        if ([string]::IsNullOrWhiteSpace($path)) { continue }
        $png = Get-IconPngBase64 $path 96
        Out-Line ('OK' + "`t" + (To-B64 $path) + "`t" + $png)
      }
      Out-Line 'DONE'
    }

    'wallpaper' {
      $candidates = @()
      try { $candidates += [string](Get-ItemProperty -Path 'HKCU:\Control Panel\Desktop' -ErrorAction Stop).Wallpaper } catch { }
      $candidates += (Join-Path $env:APPDATA 'Microsoft\Windows\Themes\TranscodedWallpaper')
      foreach ($c in $candidates) {
        if (-not [string]::IsNullOrWhiteSpace($c) -and (Test-Path -LiteralPath $c)) {
          Out-Line ('OK' + "`t" + (To-B64 $c))
          exit 0
        }
      }
      Out-Line 'OK'
    }

    default { throw ('unknown action: ' + $Action) }
  }
} catch {
  $code = $null
  $msg = ''
  try {
    $code = Get-ErrorCode $_.Exception
    $msg = [string]$_.Exception.Message
  } catch { $msg = 'unknown error' }
  try {
    if ($code) { Out-Line ('ERR' + "`t" + $code + "`t" + (To-B64 $msg)) }
    else { Out-Line ('ERR' + "`t" + (To-B64 $msg)) }
  } catch { Out-Line 'ERR' }
}
