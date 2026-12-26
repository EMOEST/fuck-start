package app.liquidstartup.scene

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.liquidstartup.AppState
import app.liquidstartup.ui.Palette

fun decodeImage(bytes: ByteArray): ImageBitmap? =
    try {
        org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap()
    } catch (_: Throwable) {
        null
    }

/**
 * 窗口的底层"材质"：深炭底 + 壁纸（系统壁纸重度虚化 / 自选壁纸更清晰；可见强度由设置里的「壁纸透明度」控制）
 * + 两处极淡的柔光。它被官方 LayerBackdrop 录制，三栏玻璃材质与所有胶囊控件都从这一层 blur / lens / 取色。
 */
@Composable
fun MaterialBase(state: AppState) {
    Box(Modifier.fillMaxSize().background(Palette.base)) {
        val bmp = state.wallpaperBitmap
        if (bmp != null) {
            // 壁纸可见强度 s ∈ [0,1]：默认本地壁纸 0.86 / 系统壁纸 0.22。
            // t 是「通透度」（同 AppState.glassTransparency）：t=0 是原系统壁纸基线（深色压暗 + 模糊）；
            // t→1 时壁纸变清晰、压暗淡出、三栏玻璃 tint 大幅降低 —— 壁纸真实透出来，液态玻璃的模糊/折射才看得出来。
            val custom = state.customWallpaperActive
            val s = state.wallpaperOpacity.coerceIn(0f, 1f)
            val t = ((s - 0.22f) / 0.78f).coerceIn(0f, 1f)
            val blurDp = if (custom) lerp(18f, 0f, t) else lerp(64f, 8f, t)
            Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (blurDp > 0.5f) Modifier.blur(blurDp.dp, BlurredEdgeTreatment.Rectangle) else Modifier)
                    .graphicsLayer { alpha = s },
                contentScale = ContentScale.Crop
            )
            // 压暗渐变：s ≤ 0.22 时 0.95/0.97（s=0）→ 0.80/0.90（原系统壁纸基线）；之后随 t 淡到 0/0.10
            // （顶部完全不压暗、底部只留一点渐暗保证文字可读）
            val topAlpha: Float
            val bottomAlpha: Float
            if (s <= 0.22f) {
                val u = s / 0.22f
                topAlpha = lerp(0.95f, 0.80f, u)
                bottomAlpha = lerp(0.97f, 0.90f, u)
            } else {
                topAlpha = lerp(0.80f, 0.0f, t)
                bottomAlpha = lerp(0.90f, 0.10f, t)
            }
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(
                            Palette.base.copy(alpha = topAlpha),
                            Palette.base.copy(alpha = bottomAlpha)
                        )
                    )
                )
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                Brush.radialGradient(
                    listOf(Color.White.copy(alpha = 0.05f), Color.Transparent),
                    center = Offset(size.width * 0.62f, size.height * 0.03f),
                    radius = size.width * 0.55f
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0xFFFFE9C8).copy(alpha = 0.035f), Color.Transparent),
                    center = Offset(size.width * 0.95f, size.height * 0.85f),
                    radius = size.width * 0.5f
                )
            )
        }
    }
}
