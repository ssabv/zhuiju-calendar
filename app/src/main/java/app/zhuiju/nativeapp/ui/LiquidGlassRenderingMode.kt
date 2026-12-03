package app.zhuiju.nativeapp.ui

internal enum class LiquidGlassRenderingMode { FALLBACK, LIVE_BACKDROP }

internal fun liquidGlassRenderingMode(backdropAvailable: Boolean): LiquidGlassRenderingMode =
    if (backdropAvailable) LiquidGlassRenderingMode.LIVE_BACKDROP else LiquidGlassRenderingMode.FALLBACK