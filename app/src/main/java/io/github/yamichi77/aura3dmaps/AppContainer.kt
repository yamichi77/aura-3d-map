package io.github.yamichi77.aura3dmaps

import android.content.Context
import com.google.android.gms.location.LocationServices
import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.heading.HeadPoseSource
import io.github.yamichi77.aura3dmaps.location.FusedLocationRepository

internal class AppContainer(context: Context) {
    val settings = AppSettings(context)
    val headPoseSource = HeadPoseSource()
    val locationRepository by lazy {
        FusedLocationRepository(LocationServices.getFusedLocationProviderClient(context))
    }
}
