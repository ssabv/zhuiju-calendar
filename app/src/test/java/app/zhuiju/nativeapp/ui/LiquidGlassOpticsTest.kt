package app.zhuiju.nativeapp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassOpticsTest {
    @Test
    fun surfacesWithoutScopedBackdropUseSafeFallback() {
        assertEquals(LiquidGlassRenderingMode.FALLBACK, liquidGlassRenderingMode(backdropAvailable = false))
    }

    @Test
    fun explicitlyScopedOverlayBackdropUsesLiveRendering() {
        assertEquals(LiquidGlassRenderingMode.LIVE_BACKDROP, liquidGlassRenderingMode(backdropAvailable = true))
    }

    @Test
    fun surfacesUseReferenceBlurAndLensParameters() {
        listOf(LiquidGlassProfiles.surface, LiquidGlassProfiles.button).forEach { profile ->
            assertEquals(2f, profile.blurDp, 0.001f)
            assertEquals(12f, profile.refractionHeightDp, 0.001f)
            assertEquals(24f, profile.refractionAmountDp, 0.001f)
            assertTrue(profile.useVibrancy)
            assertTrue(!profile.chromaticAberration)
        }
        assertEquals(8f, LiquidGlassProfiles.dock.blurDp, 0.001f)
        assertEquals(24f, LiquidGlassProfiles.dock.refractionHeightDp, 0.001f)
        assertEquals(24f, LiquidGlassProfiles.dock.refractionAmountDp, 0.001f)
        assertEquals(.14f, LiquidGlassProfiles.dock.surfaceAlpha, 0.001f)
        assertTrue(LiquidGlassProfiles.dock.useVibrancy)
        assertTrue(!LiquidGlassProfiles.dock.chromaticAberration)
    }

    @Test
    fun dropletBlursBackdropAndUsesReferenceDispersion() {
        assertEquals(8f, LiquidGlassProfiles.droplet.blurDp, 0.001f)
        assertEquals(10f, LiquidGlassProfiles.droplet.refractionHeightDp, 0.001f)
        assertEquals(14f, LiquidGlassProfiles.droplet.refractionAmountDp, 0.001f)
        assertEquals(.10f, LiquidGlassProfiles.droplet.surfaceAlpha, 0.001f)
        assertTrue(LiquidGlassProfiles.droplet.chromaticAberration)
        assertTrue(!LiquidGlassProfiles.droplet.useVibrancy)
    }

    @Test
    fun dockDragClampsAndSnapsToNearestTab() {
        assertEquals(0f, LiquidDockMotion.positionAt(-25f, 400, 4, isRtl = false), 0.001f)
        assertEquals(1.5f, LiquidDockMotion.positionAt(200f, 400, 4, isRtl = false), 0.001f)
        assertEquals(3f, LiquidDockMotion.positionAt(420f, 400, 4, isRtl = false), 0.001f)
        assertEquals(2, LiquidDockMotion.settledIndex(1.6f, 4))
        assertEquals(3, LiquidDockMotion.settledIndex(20f, 4))
        assertEquals(0, LiquidDockMotion.settledIndex(1f, 0))
    }

    @Test
    fun dockTracksTabsInLayoutDirection() {
        assertEquals(0f, LiquidDockMotion.positionAt(350f, 400, 4, isRtl = true), 0.001f)
        assertEquals(3f, LiquidDockMotion.positionAt(50f, 400, 4, isRtl = true), 0.001f)
    }

    @Test
    fun dropletKeepsItsPressedSizeAtRestAndScalesUniformlyWhenHeld() {
        assertEquals(.94f, LiquidDockMotion.dropletWidthFraction(), 0.001f)
        assertEquals(1f, LiquidDockMotion.dropletScale(0f), 0.001f)
        assertEquals(1.2f, LiquidDockMotion.dropletScale(1f), 0.001f)
        assertEquals(1.2f, LiquidDockMotion.dropletScale(1.15f), 0.001f)
    }
}
