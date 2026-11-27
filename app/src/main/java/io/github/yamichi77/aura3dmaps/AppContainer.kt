package io.github.yamichi77.aura3dmaps

import android.content.Context
import android.util.Log
import com.google.android.gms.location.LocationServices
import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.ar.ArPipeline
import io.github.yamichi77.aura3dmaps.ar.ElevationModel
import io.github.yamichi77.aura3dmaps.ar.GroundElevation
import io.github.yamichi77.aura3dmaps.heading.HeadingEstimator
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.data.NetworkMonitor
import io.github.yamichi77.aura3dmaps.data.PinDetailsRepository
import io.github.yamichi77.aura3dmaps.data.address.AndroidReverseGeocoder
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.elevation.ElevationRepository
import io.github.yamichi77.aura3dmaps.data.elevation.GsiDemTileClient
import io.github.yamichi77.aura3dmaps.data.mvt.VectorTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.MapAreaRepository
import io.github.yamichi77.aura3dmaps.data.osm.OsmTileRepository
import io.github.yamichi77.aura3dmaps.data.osm.OverpassClient
import io.github.yamichi77.aura3dmaps.data.osm.PoiAreaRepository
import io.github.yamichi77.aura3dmaps.data.pins.PinCatalog
import io.github.yamichi77.aura3dmaps.data.pins.PinImport
import io.github.yamichi77.aura3dmaps.data.pins.UserPinRepository
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaGeoSearchClient
import io.github.yamichi77.aura3dmaps.data.wiki.WikipediaSummaryClient
import io.github.yamichi77.aura3dmaps.data.wikidata.CommonsPhotoClient
import io.github.yamichi77.aura3dmaps.heading.HeadPoseSource
import io.github.yamichi77.aura3dmaps.heading.NorthResolver
import io.github.yamichi77.aura3dmaps.heading.VpsTracking
import io.github.yamichi77.aura3dmaps.location.FusedLocationRepository
import java.io.FileNotFoundException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal class AppContainer(context: Context) {
    val settings = AppSettings(context)
    val headPoseSource = HeadPoseSource()
    val headingEstimator = HeadingEstimator()
    val northResolver = NorthResolver()
    val vpsTracking by lazy { VpsTracking(context, settings) }
    val locationRepository by lazy {
        FusedLocationRepository(LocationServices.getFusedLocationProviderClient(context))
    }

    private val dataScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val networkMonitor by lazy { NetworkMonitor(context) }

    private fun isOnline() = networkMonitor.online.value
    private fun networkStatus(online: Boolean) = if (online) DataStatus.OK else DataStatus.OFFLINE

    val dataStatus by lazy {
        networkMonitor.online.map(::networkStatus)
            .stateIn(dataScope, SharingStarted.Eagerly, networkStatus(isOnline()))
    }
    private val demoDataset by lazy {
        DemoDataset { path ->
            try {
                context.assets.open(path)
            } catch (_: FileNotFoundException) {
                null
            }
        }
    }
    private val vectorTileRepository by lazy {
        VectorTileRepository(context.filesDir, BuildConfig.VERSION_NAME, isOnline = ::isOnline, demoDataset = demoDataset)
    }
    val osmTileRepository by lazy {
        OsmTileRepository(
            context.filesDir, OverpassClient(BuildConfig.VERSION_NAME),
            isOnline = ::isOnline, demoDataset = demoDataset, vectorTiles = vectorTileRepository,
        )
    }
    private val wikipediaGeoSearch by lazy {
        WikipediaGeoSearchClient(context.filesDir, BuildConfig.VERSION_NAME, ::isOnline, demoDataset)
    }
    val mapAreaRepository by lazy { MapAreaRepository(osmTileRepository, ::isOnline, wikipediaGeoSearch::nearby) }
    val poiAreaRepository by lazy { PoiAreaRepository(osmTileRepository, wikipediaGeoSearch::nearby) }
    val elevationRepository by lazy {
        ElevationRepository(
            context.filesDir, GsiDemTileClient(BuildConfig.VERSION_NAME),
            isOnline = ::isOnline, demoDataset = demoDataset,
        )
    }
    fun arPipeline(demo: Boolean) = ArPipeline(ElevationModel(GroundElevation { position ->
        elevationRepository.groundElevation(position, demo)
    }), demoTokyo = demo)

    val userPinRepository by lazy { UserPinRepository(context.filesDir) }
    private val importedPins = flow {
        val importer = PinImport(context.getExternalFilesDir(null)) { Log.w("Aura3dPins", it) }
        emit(importer.load())
    }.flowOn(Dispatchers.IO).stateIn(dataScope, SharingStarted.Eagerly, emptyList())
    val pinCatalog by lazy { PinCatalog(userPinRepository, importedPins, dataScope) }
    val pinDetailsRepository by lazy {
        val commons = CommonsPhotoClient(context.filesDir, BuildConfig.VERSION_NAME, isOnline = ::isOnline)
        PinDetailsRepository(
            AndroidReverseGeocoder(context),
            WikipediaSummaryClient(context.filesDir, BuildConfig.VERSION_NAME),
            elevationRepository::groundElevation,
            wikidata = { id -> osmTileRepository.wikidata.details(listOf(id))[id] },
            commonsPhoto = commons::photo,
        )
    }
}
