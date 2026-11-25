// Ported from aura-walk-info/location/AndroidLocationRepositories.kt.
package io.github.yamichi77.aura3dmaps.location

import android.Manifest
import android.location.Location
import android.os.Looper
import androidx.annotation.RequiresPermission
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.Priority
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

private const val LOCATION_INTERVAL_MILLIS = 1_000L

class FusedLocationRepository(private val client: FusedLocationProviderClient) : LocationRepository {
    @get:RequiresPermission(anyOf = [Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION])
    override val locations: Flow<LocationSample> get() = callbackFlow {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, LOCATION_INTERVAL_MILLIS)
            .setMinUpdateIntervalMillis(LOCATION_INTERVAL_MILLIS)
            .setMaxUpdateAgeMillis(0)
            .setWaitForAccurateLocation(false)
            .build()
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.locations.forEach { trySend(it.toSample()) }
            }
        }
        client.requestLocationUpdates(request, callback, Looper.getMainLooper())
            .addOnFailureListener { close(it.takeIf { failure -> failure is SecurityException }) }
        awaitClose { client.removeLocationUpdates(callback) }
    }
}

internal val androidDistanceCalculator = DistanceCalculator { from, to ->
    val result = FloatArray(1)
    Location.distanceBetween(from.latitude, from.longitude, to.latitude, to.longitude, result)
    result[0].toDouble()
}

private fun Location.toSample() = LocationSample(
    elapsedRealtimeMillis = elapsedRealtimeNanos / 1_000_000,
    latitude = latitude,
    longitude = longitude,
    accuracyMeters = if (hasAccuracy()) accuracy else Float.POSITIVE_INFINITY,
    speedMps = speed.takeIf { hasSpeed() },
    bearingDeg = bearing.takeIf { hasBearing() },
    bearingAccuracyDeg = bearingAccuracyDegrees.takeIf { hasBearingAccuracy() },
)
