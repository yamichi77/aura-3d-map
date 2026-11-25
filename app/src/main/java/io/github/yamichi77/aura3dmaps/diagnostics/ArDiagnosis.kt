package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import io.github.yamichi77.aura3dmaps.ar.ArSession
import io.github.yamichi77.aura3dmaps.ar.LockOn
import io.github.yamichi77.aura3dmaps.ar.relativeBearing
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import androidx.xr.runtime.math.Vector3
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private const val TAG = "Aura3dAr"

internal suspend fun runArDiagnosis(ar: ArSession, pinLayerReady: () -> Boolean) = coroutineScope {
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
                val dots = frame.pins.dots.map { it.id }.toSet()
                frame.placements.forEach { pin ->
                    val display = when (pin.id) {
                        in labels -> "label"
                        in dots -> "dot"
                        else -> "omitted"
                    }
                    Log.i(TAG, "pin name=${pin.poi.name} bearing=${pin.bearingDegrees.fmt()} distance=${pin.trueDistanceMeters.fmt()} " +
                        "elevation=${pin.elevationDegrees.fmt()} render=${(pin.position - frame.input.eye).length().fmt()} " +
                        "head=${pin.headSizeMeters.fmt()} display=$display")
                }
                val landmarks = listOf(
                    Triple(DemoDataset.TOKYO_TOWER_ID, 218.0, 3_200.0),
                    Triple(DemoDataset.TOKYO_SKYTREE_ID, 51.0, 5_000.0),
                )
                for ((id, bearing, distance) in landmarks) {
                    val pin = frame.placements.firstOrNull { it.id == id }
                    check(pin?.poi?.name ?: id, pin != null && abs(relativeBearing(pin.bearingDegrees, bearing)) <= 8.0 &&
                        abs(pin.trueDistanceMeters - distance) <= 600.0 && pin.id in labels + dots,
                        "id=$id height=${pin?.poi?.heightMeters} " +
                            "bearing=${pin?.bearingDegrees?.fmt()} distance=${pin?.trueDistanceMeters?.fmt()}")
                }
                check("declutter", labels.size <= 16, "labels=${labels.size} dots=${dots.size} projected=${frame.placements.size}")
                Log.i(TAG, "artest BEGIN 今から最長20秒、札を正面に捉え、括弧が出る位置で頭を止めてください")
                val initialLock = withTimeoutOrNull(20_000) { ar.presentation.first { it.lockedPinId != null } }?.lockedPinId
                val before = ar.hud.value.compass.headBearingDegrees
                Log.i(TAG, "artest BEGIN 今から最長20秒、頭を右に約90°向けてください。before=${before?.fmt()}")
                val after = if (before != null) withTimeoutOrNull(20_000) {
                    ar.hud.first {
                        val bearingNow = it.compass.headBearingDegrees
                        bearingNow != null && relativeBearing(bearingNow, before) in 75.0..105.0
                    }.compass.headBearingDegrees
                } else null
                val turn = if (before != null && after != null) relativeBearing(after, before) else null
                check("compass", turn != null, "before=${before?.fmt()} after=${after?.fmt()} turn=${turn?.fmt()}")
                val afterLock = ar.presentation.value.lockedPinId
                check("lockOn", initialLock != null && turn != null && initialLock != afterLock,
                    "beforeLock=$initialLock afterLock=$afterLock turn=${turn?.fmt()}")
            }
            val count = ar.catchPressCount
            Log.i(TAG, "artest BEGIN 今から最長12秒、札やカードから外れた場所を一度つまんでください。catch distance=${ar.debug.catchDistance}")
            val received = withTimeoutOrNull(12_000) {
                while (ar.catchPressCount == count) delay(33)
                ar.catchPressCount - count
            }
            check("catch", received != null, "distance=${ar.debug.catchDistance} inputs=${received ?: 0}")
        }
        check("frame intervals", frames.count > 0, frames.logFields())
    } finally {
        changes.cancelAndJoin()
        Log.i(TAG, "artest done pass=$pass fail=$fail")
    }
}

private fun Double.fmt() = String.format(Locale.ROOT, "%.2f", this)
