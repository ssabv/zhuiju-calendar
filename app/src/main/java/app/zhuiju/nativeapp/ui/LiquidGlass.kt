package app.zhuiju.nativeapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import kotlin.math.roundToInt

internal data class LiquidGlassProfile(
    val blurDp: Float,
    val refractionHeightDp: Float,
    val refractionAmountDp: Float,
    val surfaceAlpha: Float,
    val chromaticAberration: Boolean = false,
    val useVibrancy: Boolean = true,
)

internal object LiquidGlassProfiles {
    val surface = LiquidGlassProfile(blurDp = 2f, refractionHeightDp = 12f, refractionAmountDp = 24f, surfaceAlpha = .12f)
    val dock = LiquidGlassProfile(blurDp = 8f, refractionHeightDp = 24f, refractionAmountDp = 24f, surfaceAlpha = .14f)
    val button = LiquidGlassProfile(blurDp = 2f, refractionHeightDp = 12f, refractionAmountDp = 24f, surfaceAlpha = .14f)
    // The pressed droplet resamples the same captured content as the dock.
    // Keeping its blur identical prevents unsampled foreground text bleeding through.
    val droplet = LiquidGlassProfile(
        blurDp = 8f,
        refractionHeightDp = 10f,
        refractionAmountDp = 14f,
        surfaceAlpha = .10f,
        chromaticAberration = true,
        useVibrancy = false,
    )
}

internal val LocalLiquidBackdrop = compositionLocalOf<LayerBackdrop?> { null }
internal val LocalLiquidGlassTilt = compositionLocalOf { Offset.Zero }

internal object LiquidDockMotion {
    fun dropletWidthFraction(): Float = .94f

    fun dropletScale(pressProgress: Float): Float =
        1f + .2f * pressProgress.coerceIn(0f, 1f)

    fun positionAt(x: Float, width: Int, tabCount: Int, isRtl: Boolean): Float {
        if (width <= 0 || tabCount <= 0) return 0f
        val fromStart = if (isRtl) width - x else x
        return (fromStart / width * tabCount - .5f).coerceIn(0f, (tabCount - 1).toFloat())
    }

    fun settledIndex(position: Float, tabCount: Int): Int =
        if (tabCount <= 0) 0 else position.roundToInt().coerceIn(0, tabCount - 1)
}

internal fun Modifier.liquidGlassSurface(cornerRadius: Dp): Modifier =
    liquidGlassSurface(RoundedCornerShape(cornerRadius), LiquidGlassProfiles.surface)

internal fun Modifier.liquidGlassSurface(
    shape: Shape,
    profile: LiquidGlassProfile,
    refractionProgress: Float = 1f,
): Modifier = composed {
    val backdrop = LocalLiquidBackdrop.current
    val tilt = LocalLiquidGlassTilt.current
    val progress = refractionProgress.coerceIn(0f, 1f)
    when (liquidGlassRenderingMode(backdrop != null)) {
        LiquidGlassRenderingMode.FALLBACK ->
            background(Color.White.copy(alpha = profile.surfaceAlpha), shape)
                .border(
                    width = 1.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = .86f),
                            Color.Black.copy(alpha = .07f),
                            Color.White.copy(alpha = .68f),
                        ),
                    ),
                    shape = shape,
                )
        LiquidGlassRenderingMode.LIVE_BACKDROP -> drawBackdrop(
            backdrop = checkNotNull(backdrop),
            shape = { shape },
            effects = {
                if (profile.useVibrancy) {
                    vibrancy()
                }
                if (profile.blurDp > 0f) {
                    blur(profile.blurDp.dp.toPx())
                }
                if (progress > 0f) {
                    lens(
                        refractionHeight = profile.refractionHeightDp.dp.toPx() * progress,
                        refractionAmount = profile.refractionAmountDp.dp.toPx() * progress,
                        depthEffect = false,
                        chromaticAberration = profile.chromaticAberration,
                    )
                }
            },
            onDrawSurface = {
                drawRect(
                    Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = profile.surfaceAlpha * 2.8f), Color.White.copy(alpha = profile.surfaceAlpha * 1.6f)),
                    ),
                )
                drawRect(
                    Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = profile.surfaceAlpha * 3.2f),
                            Color.White.copy(alpha = profile.surfaceAlpha * .9f),
                            Color.Transparent,
                        ),
                        start = Offset(
                            size.width * (.08f + (tilt.x + 1f) * .10f),
                            size.height * (.04f + (tilt.y + 1f) * .03f),
                        ),
                        end = Offset(
                            size.width * (.92f - tilt.x * .10f),
                            size.height * (.72f - tilt.y * .08f),
                        ),
                    ),
                )
            },
        )
    }
}
