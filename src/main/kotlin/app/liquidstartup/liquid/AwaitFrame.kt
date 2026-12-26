package app.liquidstartup.liquid

import kotlinx.coroutines.delay

// 来自官方目录 skikoMain/…/catalog/utils/Coroutines.kt：桌面端用一帧时长延时近似下一帧
suspend fun awaitFrame() {
    delay(1000L / 60L)
}
