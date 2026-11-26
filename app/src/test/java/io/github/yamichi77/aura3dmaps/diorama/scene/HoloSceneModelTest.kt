package io.github.yamichi77.aura3dmaps.diorama.scene

import androidx.xr.runtime.math.Pose
import io.github.yamichi77.aura3dmaps.diagnostics.modeViewAngles
import io.github.yamichi77.aura3dmaps.diorama.geometry.BaseMesher
import io.github.yamichi77.aura3dmaps.diorama.geometry.BUILDING_RING_COUNT
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshData
import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.location.MotionState
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoloSceneModelTest {
    @Test
    fun tableUsesWorldLevelAndHorizontalHeadYaw() {
        assertEquals(Vec3(0.0, -0.5, -0.95), tablePose().position)
        val placement = tablePose(Vec3(2.0, 1.7, -3.0), yawDegrees = -90.0)
        assertEquals(2.95, placement.position.x, 1e-8)
        assertEquals(1.2, placement.position.y, 1e-8)
        assertEquals(-3.0, placement.position.z, 1e-8)
        assertEquals(-90.0, placement.yawDegrees, 0.0)
        val pose = yawPose(placement.yawDegrees, placement.position)
        assertEquals(0f, pose.rotation.x, 1e-6f)
        assertEquals(0f, pose.rotation.z, 1e-6f)
        assertEquals(1f, pose.forward.x, 1e-6f)
        assertEquals(0f, pose.forward.y, 1e-6f)
    }

    @Test
    fun tableReturnsInFrontAndBelowTheEyeWithEitherParent() {
        val anchor = yawPose(42.0, Vec3(2.0, -0.2, -3.0))
        val parents = listOf(Pose.Identity, anchor, Pose.Identity)
        val heads = listOf(
            Vec3(0.1, 1.7, 0.0) to -20.0,
            Vec3(2.0, 1.9, -2.0) to 100.0,
            Vec3(-0.8, 1.7, 2.0) to -140.0,
        )
        for ((parent, head) in parents.zip(heads)) {
            val (eye, yaw) = head
            val target = tablePose(eye, yaw)
            val activityPose = yawPose(target.yawDegrees, target.position)
            val localPose = tablePoseInParent(activityPose, parent)
            val center = yawPose(yaw, eye).inverse.compose(parent.compose(localPose)).translation
            val view = modeViewAngles(center)
            assertTrue(view.inHoloView)
            assertEquals(0.0, view.yaw, 1e-4)
            assertEquals(-27.76, view.pitch, 0.01)
            assertEquals(1.074f, view.distance, 0.001f)
        }
    }

    @Test
    fun openingDrawsRimThenRaisesRingsAndDropsPins() {
        val opening = HoloPhase.APPEARING
        val rim = BaseMesher.rimSegments()
        assertEquals(12, rim.size)
        assertEquals(BaseMesher.build().rim.triangleCount, rim.sumOf(MeshData::triangleCount))
        assertEquals(1f, HoloAnimator.rimAlpha(opening, 0.25, 5))
        assertEquals(0f, HoloAnimator.rimAlpha(opening, 0.25, 6))
        assertEquals(0f, HoloAnimator.detailAlpha(opening, 0.50))
        assertEquals(0.5f, HoloAnimator.detailAlpha(opening, 0.65), 1e-6f)
        assertTrue(HoloAnimator.ringScale(opening, 0.90, 0) > 0f)
        assertEquals(0f, HoloAnimator.ringScale(opening, 0.90, 1))
        assertEquals(1f, HoloAnimator.ringScale(opening, 1.8, 5))

        val landing = HoloAnimator.pinLandingTime(0)
        assertEquals(0.06, HoloAnimator.pinFallHeight(landing - 0.20, 0), 1e-8)
        assertEquals(0.045, HoloAnimator.pinFallHeight(landing - 0.10, 0), 1e-8)
        assertEquals(0.0, HoloAnimator.pinFallHeight(landing, 0), 1e-8)
        assertTrue(HoloAnimator.pinFallHeight(landing, 5) > 0)
        assertEquals(180.0, HoloAnimator.spin(4.0, period = 8.0), 1e-8)
    }

    @Test
    fun closingSinksOuterRingFirstAndZoomHasAHiddenSwapPoint() {
        assertEquals(1f, HoloAnimator.ringScale(HoloPhase.DISAPPEARING, 0.10, 0))
        assertTrue(HoloAnimator.ringScale(HoloPhase.DISAPPEARING, 0.10, 5) < 1f)
        assertEquals(0f, HoloAnimator.rimScale(HoloPhase.DISAPPEARING, 0.60))
        assertEquals(0f, HoloAnimator.ringScale(HoloPhase.ZOOM_OUT, 0.25, 0))
        assertEquals(0f, HoloAnimator.ringScale(HoloPhase.ZOOM_WAIT, 1.0, 0))
        assertEquals(1f, HoloAnimator.ringScale(HoloPhase.ZOOM_IN, 0.50, 5))
    }

    @Test
    fun panShowsFlatAndScansWhileSinkingThenRaisesRingsAndDropsPins() {
        val release = 1_000_000_000L
        val pan = HoloPanTransition(release, List(BUILDING_RING_COUNT) { 1f })
        fun at(ms: Long) = release + ms * 1_000_000

        assertEquals(HoloPanTransition.Stage.SINKING, pan.stage(at(0)))
        assertFalse(pan.flatShown)
        pan.showFlat()
        assertTrue(pan.flatShown)
        assertFalse(pan.canRise(at(100)))
        assertEquals(0.5f, pan.ringScale(at(100), 0), 1e-6f)
        assertEquals(0.5f, pan.ringScale(at(100), 5), 1e-6f)
        assertEquals(0.2f, pan.scanProgress(at(100)), 1e-6f)
        assertEquals(0f, pan.ringScale(at(200), 5))
        assertEquals(HoloPanTransition.Stage.WAITING, pan.stage(at(200)))
        assertEquals(1f, pan.scanProgress(at(500)))
        assertEquals(1f, pan.scanProgress(at(650)))
        assertEquals(null, pan.dropElapsed(at(650)))

        pan.beginRise(at(650))
        assertEquals(HoloPanTransition.Stage.RISING, pan.stage(at(650)))
        assertTrue(pan.ringScale(at(750), 0) > 0f)
        assertEquals(0f, pan.ringScale(at(750), 1))
        assertEquals(1f, pan.ringScale(at(1_050), 0))
        assertEquals(0f, pan.ringScale(at(1_250), 5))
        assertEquals(1f, pan.ringScale(at(1_650), 5))
        assertEquals(HoloPanTransition.Stage.DROPPING, pan.stage(at(1_650)))
        assertEquals(0.06, HoloAnimator.pinDropHeight(checkNotNull(pan.dropElapsed(at(1_650))), 0), 1e-8)
        assertEquals(0.045, HoloAnimator.pinDropHeight(checkNotNull(pan.dropElapsed(at(1_750))), 0), 1e-8)
        assertEquals(0.0, HoloAnimator.pinDropHeight(checkNotNull(pan.dropElapsed(at(1_850))), 0), 1e-8)
        assertEquals(HoloPanTransition.Stage.COMPLETE, pan.stage(at(1_931)))
    }

    @Test
    fun repeatingPanSinksFromTheInterruptedRingScalesAndWaitsForItsOwnMap() {
        val first = HoloPanTransition(0L, List(BUILDING_RING_COUNT) { 1f })
        first.showFlat()
        first.beginRise(200_000_000L)
        val nextRelease = 380_000_000L
        val scales = List(BUILDING_RING_COUNT) { first.ringScale(nextRelease, it) }
        val next = HoloPanTransition(nextRelease, scales)

        assertEquals(HoloPanTransition.Stage.SINKING, next.stage(nextRelease))
        assertEquals(scales[0], next.ringScale(nextRelease, 0))
        assertEquals(0f, next.ringScale(nextRelease, 5))
        assertEquals(0f, next.scanProgress(nextRelease))
        assertFalse(next.flatShown)
        assertEquals(0f, next.ringScale(581_000_000L, 0))
        assertFalse(next.canRise(581_000_000L))
        next.showFlat()
        assertTrue(next.canRise(581_000_000L))
        next.beginRise(581_000_000L)
        assertEquals(0f, next.ringScale(581_000_000L, 0))
        assertEquals(HoloPanTransition.Stage.RISING, next.stage(681_000_000L))
    }

    @Test
    fun walkingDimsAndFastDisablesIndependentlyOfAnimation() {
        assertEquals(HoloVisibility(true, 1f), holoVisibility(MotionState.STOPPED))
        assertEquals(HoloVisibility(true, 0.35f), holoVisibility(MotionState.WALKING))
        assertEquals(HoloVisibility(false, 0f), holoVisibility(MotionState.FAST))
        assertTrue(holoVisibility(MotionState.NO_FIX).enabled)
    }

    @Test
    fun packsFloat3ThenRgbaBytesAndIntIndicesInNativeOrder() {
        val positions = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f)
        val colors = floatArrayOf(1f, 0f, 0f, 0.25f, 0f, 1f, 0f, 0.5f, 0f, 0f, 1f, 0.75f)
        val expectedRgba = intArrayOf(255, 0, 0, 64, 0, 255, 0, 128, 0, 0, 255, 191)
        val indices = intArrayOf(2, 0, 1)
        val mesh = MeshData(positions, colors, indices)
        val packed = checkNotNull(mesh.pack(true))
        assertEquals(3, packed.vertexCount)
        assertEquals(3, packed.indexCount)
        assertEquals(16, packed.stride)
        assertEquals(48, packed.vertices.remaining())
        assertEquals(ByteOrder.nativeOrder(), packed.vertices.order())
        val vertices = packed.vertices.duplicate().order(packed.vertices.order())
        repeat(3) { vertex ->
            assertArrayEquals(
                positions.copyOfRange(3 * vertex, 3 * vertex + 3),
                FloatArray(3) { vertices.getFloat() }, 0f,
            )
            assertArrayEquals(
                expectedRgba.copyOfRange(4 * vertex, 4 * vertex + 4),
                IntArray(4) { vertices.get().toUByte().toInt() },
            )
        }
        val packedIndices = IntArray(3)
        packed.indices.asIntBuffer().get(packedIndices)
        assertArrayEquals(indices, packedIndices)
        assertEquals(Rgba(1f, 1f, 1f), packed.materialColor)

        val fallback = checkNotNull(mesh.pack(false))
        assertFalse(fallback.hasVertexColors)
        assertEquals(12, fallback.stride)
        assertEquals(36, fallback.vertices.remaining())
        assertEquals(Rgba(1f / 3, 1f / 3, 1f / 3, 0.5f), fallback.materialColor)
        assertEquals(0.30f, checkNotNull(mesh.pack(false, fallbackAlphaLimit = 0.30f)).materialColor.alpha)
    }

    @Test
    fun clampsPackedColorChannelsToUnsignedByteRange() {
        val mesh = MeshData(FloatArray(3), floatArrayOf(-0.5f, 1.5f, 0.5f, 1f), intArrayOf(0, 0, 0))
        val vertices = checkNotNull(mesh.pack(true)).vertices

        assertArrayEquals(intArrayOf(0, 255, 128, 255), IntArray(4) { vertices.get(12 + it).toUByte().toInt() })
    }

    @Test
    fun packedSweepAlphaStaysWithinSurfaceLimit() {
        val sweep = BaseMesher.build().sweep
        val packed = checkNotNull(sweep.pack(true))

        val maxAlpha = (0 until packed.vertexCount).maxOf { vertex ->
            packed.vertices.get(vertex * packed.stride + 15).toUByte().toInt()
        }
        assertEquals(76, maxAlpha)
    }
}
