package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.xr.runtime.math.Vector3
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Ported from aura-walk-info/ui/hud/HudPlacementTest.kt (left panel geometry).
class HudPlacementTest {
    @Test
    fun leftPanelIsOnSphereAndFacesHead() {
        val pose = HudPlacement.pose(-22f, -14f)
        val position = pose.translation
        assertEquals(-22.0, Math.toDegrees(atan2(position.x, -position.z).toDouble()), 0.0001)
        assertEquals(-14.0, Math.toDegrees(atan2(position.y, hypot(position.x, position.z)).toDouble()), 0.0001)
        assertEquals(1.5f, position.length, 0.0001f)
        val towardHead = -position / position.length
        assertTrue(Vector3.distance(towardHead, pose.backward) < 0.0001f)
    }

    @Test
    fun scaledDpOffsetsCompensateForTheViewOrigin() {
        val placement = HudPlacement.translationInDp(Vector3(-0.5f, -0.25f, -1.25f), 1000f, 0.5f)
        assertEquals(Vector3(-1_000f, -500f, -2_000f), placement)
    }
}
