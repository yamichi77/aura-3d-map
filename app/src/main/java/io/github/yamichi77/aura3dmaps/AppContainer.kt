package io.github.yamichi77.aura3dmaps

import android.content.Context
import com.google.android.gms.location.LocationServices
import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.heading.HeadingEstimator
import io.github.yamichi77.aura3dmaps.heading.HeadPoseSource
import io.github.yamichi77.aura3dmaps.heading.ManualAlignment
import io.github.yamichi77.aura3dmaps.heading.NorthResolver
import io.github.yamichi77.aura3dmaps.heading.VpsTracking
import io.github.yamichi77.aura3dmaps.location.FusedLocationRepository

internal class AppContainer(context: Context) {
    val settings = AppSettings(context)
    val headPoseSource = HeadPoseSource()
    val headingEstimator = HeadingEstimator()
    val manualAlignment = ManualAlignment()
    val northResolver = NorthResolver(manualAlignment)
    val vpsTracking by lazy { VpsTracking(context, settings) }
    val locationRepository by lazy {
        FusedLocationRepository(LocationServices.getFusedLocationProviderClient(context))
    }
}
