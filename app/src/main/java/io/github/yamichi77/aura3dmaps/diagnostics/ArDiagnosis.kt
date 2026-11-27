package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import androidx.xr.scenecore.Space
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.ArPipeline
import io.github.yamichi77.aura3dmaps.ar.ArProjectionFrame
import io.github.yamichi77.aura3dmaps.ar.categoryName
import io.github.yamichi77.aura3dmaps.ar.LockOn
import io.github.yamichi77.aura3dmaps.ar.PinDeclutter
import io.github.yamichi77.aura3dmaps.ar.relativeBearing
import io.github.yamichi77.aura3dmaps.ar.scene.CatchMesh
import io.github.yamichi77.aura3dmaps.ar.scene.CompassMarkLayer
import io.github.yamichi77.aura3dmaps.ar.CompassMark
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import io.github.yamichi77.aura3dmaps.heading.HeadingAxes
import androidx.xr.runtime.math.Vector3
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private const val TAG = "Aura3dAr"

internal suspend fun runArDiagnosis(
    ar: ArSession, catch: CatchMesh, compassMarks: CompassMarkLayer, pinLayerReady: () -> Boolean,
) = coroutineScope {
    var pass = 0
    var fail = 0
    fun check(name: String, ok: Boolean, fields: String) {
        if (ok) pass++ else fail++
        Log.i(TAG, "$name ${if (ok) "PASS" else "FAIL"} $fields")
    }
    val changes = launch {
        var last: String? = null
        ar.presentation.collect { show ->
            if (show.lockedPinId != last) {
                val pin = show.visuals.visible.firstOrNull { it.placement.id == show.lockedPinId }?.placement
                val forward = show.headPose?.transformVector(Vector3(0f, 0f, -1f))?.toVec3()
                val angle = if (pin != null && forward != null) LockOn.angleToTarget(forward, pin.position - show.eye) else null
                Log.i(TAG, "lock previous=$last next=${show.lockedPinId} angle=${angle?.fmt()}")
                last = show.lockedPinId
            }
        }
    }
    try {
        val (_, frames) = FrameStats().measure {
            val ready = withTimeoutOrNull(12_000) {
                while (!pinLayerReady()) delay(33)
                ar.projection.filterNotNull().first { frame -> frame.placements.size >= 2 }
            }
            check("pins", ready != null, "anchor=${pinLayerReady()} projected=${ready?.placements?.size ?: 0}")
            if (ready != null) {
                val frame = ar.projection.value ?: ready
                val labels = frame.pins.visible.map { it.id }.toSet()
                withContext(Dispatchers.Default) {
                    Log.i(TAG, frame.pinCountFields())
                    // Per-pin logging for the full feed stalled the main thread on the Tokyo demo.
                    frame.pins.visible.forEach { pin ->
                        val display = if (pin.clusterMembers.isEmpty()) "label" else "cluster"
                        Log.i(TAG, "pin name=${pin.poi.name} bearing=${pin.bearingDegrees.fmt()} distance=${pin.trueDistanceMeters.fmt()} " +
                            "elevation=${pin.elevationDegrees.fmt()} render=${(pin.position - frame.input.eye).length().fmt()} " +
                            "head=${pin.headSizeMeters.fmt()} display=$display")
                    }
                }
                val landmarks = listOf(
                    Triple(DemoDataset.TOKYO_TOWER_ID, 218.0, 3_200.0),
                    Triple(DemoDataset.TOKYO_SKYTREE_ID, 51.0, 5_000.0),
                )
                for ((id, bearing, distance) in landmarks) {
                    val pin = frame.placements.firstOrNull { it.id == id }
                    check(pin?.poi?.name ?: id, pin != null && abs(relativeBearing(pin.bearingDegrees, bearing)) <= 8.0 &&
                        abs(pin.trueDistanceMeters - distance) <= 600.0 && pin.id in labels,
                        "id=$id height=${pin?.poi?.heightMeters} " +
                            "bearing=${pin?.bearingDegrees?.fmt()} distance=${pin?.trueDistanceMeters?.fmt()}")
                }
                check("declutter", labels.size <= PinDeclutter.MAX_VISIBLE &&
                    frame.placements.size <= ArPipeline.MAX_CANDIDATES,
                    "labels=${labels.size} projected=${frame.placements.size}")
                Log.i(TAG, "artest BEGIN 今から最長20秒、札を正面に捉え、括弧が出る位置で頭を止めてください")
                val initialLock = withTimeoutOrNull(20_000) { ar.presentation.first { it.lockedPinId != null } }?.lockedPinId
                fun markPositions() = compassMarks.visibleEntities.mapValues { (_, mark) -> mark.getPose(Space.ACTIVITY).translation }
                val initialMarks = markPositions()
                val compass = ArCompassTurn(ar.latestTrackedHead()?.yawDegrees)
                Log.i(TAG, "artest BEGIN 今から20秒、頭を右に約90°向けて、その向きで止めてください。before=${compass.before?.fmt()}")
                withTimeoutOrNull(20_000) {
                    ar.headSamples.collect { sample ->
                        if (sample != null && sample === ar.latestTrackedHead()) compass.observe(sample.yawDegrees)
                    }
                }
                val turn = compass.peakTurn
                val turnedRight = turn != null && turn in 75.0..105.0
                val afterMarks = markPositions()
                val drift = initialMarks.mapNotNull { (name, start) -> afterMarks[name]?.let { (it - start).length } }
                val maximumDrift = drift.maxOrNull()
                check("compassMarks", turnedRight && drift.size == CompassMark.all.size &&
                    maximumDrift != null && maximumDrift <= WORLD_UI_TOLERANCE_METERS,
                    "marks=${drift.size} maxDriftMeters=$maximumDrift turn=${turn?.fmt()} samples=${compass.samples}")
                val afterLock = ar.presentation.value.lockedPinId
                check("lockOn", initialLock != null && turnedRight && initialLock != afterLock,
                    "beforeLock=$initialLock afterLock=$afterLock turn=${turn?.fmt()}")
            }
            val count = catch.pinchCount
            Log.i(TAG, "artest BEGIN 今から最長12秒、札に頭を向けて括弧を出し、札やカードから外れた空中を一度つまんでください。catch distance=${CatchMesh.DISTANCE_METERS}")
            val received = withTimeoutOrNull(12_000) {
                while (catch.pinchCount == count) delay(33)
                catch.pinchCount - count
            }
            check("catch", received != null && catch.lastSelected != null,
                "distance=${CatchMesh.DISTANCE_METERS} inputs=${received ?: 0} selected=${catch.lastSelected.takeIf { received != null }}")
        }
        check("frame intervals", frames.count > 0 && frames.max <= 100.0, frames.logFields())
    } finally {
        changes.cancelAndJoin()
        Log.i(TAG, "artest done pass=$pass fail=$fail")
    }
}

internal fun ArProjectionFrame.pinCountFields(): String {
    val counts = placements.groupingBy { it.poi.categoryName() }.eachCount().toSortedMap()
    val sizes = pins.visible.map { it.clusterMembers.size }.filter { it > 0 }
    return "pinCounts feed=${input.pins.size} eligible=${eligibleCounts.values.sum()} " +
        "eligibleCategories=${eligibleCounts.toSortedMap()} projected=${placements.size} projectedCategories=$counts " +
        "labels=${pins.visible.size} clusters=${sizes.size} clusterSizes=$sizes"
}

internal class ArCompassTurn(initialYaw: Double?) {
    var before = initialYaw?.takeIf(Double::isFinite)
        private set
    var after: Double? = null
        private set
    var peakTurn: Double? = null
        private set
    var samples = 0
        private set

    fun observe(yaw: Double?) {
        if (yaw == null || !yaw.isFinite()) return
        samples++
        val base = before ?: yaw.also { before = it }
        val turn = relativeBearing(yaw * HeadingAxes.YAW_TO_CLOCKWISE, base * HeadingAxes.YAW_TO_CLOCKWISE)
        if (abs(turn) > (peakTurn?.let(::abs) ?: -1.0)) {
            after = yaw
            peakTurn = turn
        }
    }
}

private fun Double.fmt() = String.format(Locale.ROOT, "%.2f", this)
