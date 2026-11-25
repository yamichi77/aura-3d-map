// Ported from aura-walk-info/geospatial/VpsTracking.kt.
package io.github.yamichi77.aura3dmaps.heading

import android.content.Context
import android.location.Location
import android.location.altitude.AltitudeConverter
import android.os.SystemClock
import android.util.Log
import androidx.xr.arcore.ArDevice
import androidx.xr.arcore.CreateGeospatialPoseFromPoseSuccess
import androidx.xr.arcore.Geospatial
import androidx.xr.arcore.TrackingState
import androidx.xr.arcore.VpsAvailabilityAvailable
import androidx.xr.runtime.Config
import androidx.xr.runtime.GeospatialMode
import androidx.xr.runtime.Session
import androidx.xr.runtime.SessionConfigureSuccess
import androidx.xr.runtime.math.GeospatialPose
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.IOException
import kotlin.math.atan2
import kotlin.math.hypot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AuraGeo"
private const val VPS_MAX_HORIZONTAL_METERS = 5.0
internal const val MAX_VPS_YAW_DEGREES = 10.0
private const val VPS_RECHECK_METERS = 500.0
private const val SAMPLE_MS = 100L
private const val MAX_SAMPLE_AGE_MS = 250L

internal enum class VpsStatus {
    NO_CONSENT, IDLE, COVERAGE_PENDING, COVERAGE_UNAVAILABLE, NOT_RUNNING, TRACKING_LOST,
    LOW_ACCURACY, POSE_UNAVAILABLE, READY,
}

internal fun vpsStatus(
    consent: Boolean, demand: Boolean, available: Boolean?, running: Boolean, tracking: Boolean,
    horizontal: Double, yaw: Double,
): VpsStatus = vpsRequestBlocker(consent, demand, available) ?: when {
    !tracking -> VpsStatus.TRACKING_LOST
    !running -> VpsStatus.NOT_RUNNING
    !isVpsAccurate(horizontal, yaw) -> VpsStatus.LOW_ACCURACY
    else -> VpsStatus.READY
}

private fun vpsRequestBlocker(consent: Boolean, demand: Boolean, available: Boolean?): VpsStatus? = when {
    !consent -> VpsStatus.NO_CONSENT
    !demand -> VpsStatus.IDLE
    available == null -> VpsStatus.COVERAGE_PENDING
    !available -> VpsStatus.COVERAGE_UNAVAILABLE
    else -> null
}

private fun isVpsAccurate(horizontal: Double, yaw: Double) =
    horizontal in 0.0..VPS_MAX_HORIZONTAL_METERS && yaw in 0.0..MAX_VPS_YAW_DEGREES

internal fun needsVpsCoverageCheck(previous: LatLng?, current: LatLng) =
    previous == null || GeoMath.distanceMeters(previous, current) >= VPS_RECHECK_METERS

/** Compare the same head forward vector in perception space and in East-Up-South. */
internal fun vpsNorth(localForward: Vector3, eastUpSouthForward: Vector3, yawAccuracy: Double): NorthEstimate? {
    val east = eastUpSouthForward.x.toDouble()
    val north = -eastUpSouthForward.z.toDouble()
    val x = localForward.x.toDouble()
    val z = localForward.z.toDouble()
    if (!(hypot(east, north) > 1e-6 && hypot(x, z) > 1e-6)) return null
    val offset = normalizeDegrees(Math.toDegrees(atan2(east, north)) - HeadingAxes.travelBearing(x, z))
    return offset.takeIf(Double::isFinite)?.let { NorthEstimate(it, yawAccuracy) }
}

internal data class VpsFix(val north: NorthEstimate, val eyePose: GeospatialPose)

/** The session owner runs and cancels tracking on the main dispatcher. */
internal class VpsTracking(private val context: Context, private val settings: AppSettings) {
    private val consent = MutableStateFlow(settings.vpsConsent)
    private val altitudeConverter = AltitudeConverter()
    private val altitudeDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var sample: VpsFix? = null
    private var sampledAt = 0L
    private var geospatial: Geospatial? = null
    private var device: ArDevice? = null

    fun setConsent(allowed: Boolean) {
        settings.vpsConsent = allowed
        consent.value = allowed
    }

    fun fix(now: Long): VpsFix? {
        val current = sample ?: return null
        if (!consent.value || now - sampledAt !in 0..MAX_SAMPLE_AGE_MS) return null
        val state = geospatial?.state?.value ?: return null
        return current.takeIf { state.status(device) == VpsStatus.READY }
    }

    /** Convert at the projection update rate, outside the tracking loop. */
    suspend fun eyeMslAltitudeMeters(fix: VpsFix): Double? = withContext(altitudeDispatcher) {
        val pose = fix.eyePose
        val location = Location("VPS").apply {
            latitude = pose.latitude
            longitude = pose.longitude
            altitude = pose.altitude
        }
        // ARCore supplies WGS84 ellipsoid altitude; DEM and GPS MSL use sea-level altitude.
        try {
            altitudeConverter.addMslAltitudeToLocation(context, location)
            location.mslAltitudeMeters.takeIf { location.hasMslAltitude() && it.isFinite() }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun run(session: Session, position: StateFlow<LatLng?>, demand: StateFlow<Boolean>) {
        consent.combine(demand) { allowed, needed -> vpsRequestBlocker(allowed, needed, available = true) }
            .collectLatest { blocker ->
                if (blocker == null) trackWhenCovered(session, position)
                else Log.i(TAG, "VPS reason=$blocker")
            }
    }

    private suspend fun trackWhenCovered(session: Session, position: StateFlow<LatLng?>) = coroutineScope {
        val geo = try {
            Geospatial.getInstance(session)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.i(TAG, "VPS reason=API_UNAVAILABLE type=${error.javaClass.simpleName}")
            return@coroutineScope
        }
        var checkedAt: LatLng? = null
        val available = MutableStateFlow<Boolean?>(null)
        launch {
            position.filterNotNull().filter { needsVpsCoverageCheck(checkedAt, it) }.collectLatest { current ->
                available.value = null
                checkedAt = current
                val result = try {
                    withTimeoutOrNull(10_000L) { geo.checkVpsAvailability(current.lat, current.lng) }
                        ?.let { (it is VpsAvailabilityAvailable) to it.javaClass.simpleName } ?: (false to "TIMEOUT")
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    false to error.javaClass.simpleName
                }
                available.value = result.first
                Log.i(TAG, "availability=${result.second}")
            }
        }
        available.collectLatest { if (it == true) track(session, geo) }
    }

    private suspend fun track(session: Session, geo: Geospatial) {
        try {
            if (!configure(session, GeospatialMode.SPATIAL)) {
                Log.i(TAG, "VPS reason=CONFIGURATION_FAILED")
                return
            }
            geospatial = geo
            val head = ArDevice.getInstance(session)
            device = head
            var previous: VpsStatus? = null
            while (true) {
                val now = SystemClock.elapsedRealtime()
                val state = geo.state.value
                var status = state.status(head)
                sample = if (status == VpsStatus.READY) sampleFix(geo, head.state.value.devicePose) else null
                if (status == VpsStatus.READY && sample == null) status = VpsStatus.POSE_UNAVAILABLE
                sampledAt = now
                if (status != previous) {
                    Log.i(TAG, "VPS reason=$status horizontal=${state.horizontalAccuracy} yaw=${state.orientationYawAccuracy}")
                    previous = status
                }
                delay(SAMPLE_MS)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.i(TAG, "VPS reason=TRACKER_ERROR type=${error.javaClass.simpleName}")
        } finally {
            sample = null
            geospatial = null
            device = null
            withContext(NonCancellable) {
                try {
                    val disabled = configure(session, GeospatialMode.DISABLED)
                    Log.i(TAG, "VPS reason=TRACKER_STOPPED disabled=$disabled")
                } catch (error: Exception) {
                    Log.w(TAG, "VPS disable error=${error.javaClass.simpleName}")
                }
            }
        }
    }

    private fun sampleFix(geo: Geospatial, pose: Pose): VpsFix? {
        val result = geo.createGeospatialPoseFromPose(pose) as? CreateGeospatialPoseFromPoseSuccess ?: return null
        if (!isVpsAccurate(result.horizontalAccuracy, result.orientationYawAccuracy)) return null
        val forward = Vector3(0f, 0f, HeadingAxes.FORWARD_Z.toFloat())
        val north = vpsNorth(
            pose.transformVector(forward),
            Pose(rotation = result.pose.eastUpSouthQuaternion).transformVector(forward),
            result.orientationYawAccuracy,
        ) ?: return null
        return VpsFix(north, result.pose)
    }

    private fun Geospatial.State.status(device: ArDevice?) = vpsStatus(
        true, true, true, geospatialTrackingState == Geospatial.GeospatialTrackingState.RUNNING,
        device?.state?.value?.trackingState == TrackingState.TRACKING, horizontalAccuracy, orientationYawAccuracy,
    )

    private fun configure(session: Session, mode: GeospatialMode) = session.config.geospatial == mode ||
        session.configure(Config.Builder(session.config).setGeospatial(mode).build()) is SessionConfigureSuccess
}
