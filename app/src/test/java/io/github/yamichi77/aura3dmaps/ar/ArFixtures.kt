package io.github.yamichi77.aura3dmaps.ar

import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

internal val tokyoStation = LatLng(35.6812, 139.7671)
internal val tokyoTower = LatLng(35.6586, 139.7454)
internal val skytree = LatLng(35.7101, 139.8107)
internal val origin = Vec3(0.0, 0.0, 0.0)

internal fun testPoi(
    id: String,
    position: LatLng = tokyoStation,
    category: PoiCategory = PoiCategory.BUILDING,
    height: Double? = null,
    ground: Double? = null,
    importance: Double = 0.6,
    source: PoiSource = PoiSource.DEMO,
) = Poi(id, id, position, category, height, false, ground, importance, source = source)

internal fun pointAt(distance: Double, bearing: Double): LatLng {
    val angle = Math.toRadians(bearing)
    return GeoMath.fromEnu(tokyoStation, distance * sin(angle), distance * cos(angle))
}

internal fun placement(
    id: String,
    bearing: Double,
    elevation: Double = 0.0,
    distance: Double = 300.0,
    importance: Double = 0.6,
    category: PoiCategory = PoiCategory.BUILDING,
    uncertainty: Double = 10.0,
    eye: Vec3 = origin,
): ArPinPlacement {
    val poi = testPoi(id, category = category, importance = importance)
    val ray = directionInPerception(bearing, 0.0) + Vec3(0.0, tan(Math.toRadians(elevation)), 0.0)
    return ArPinPlacement(
        id, poi, distance, bearing, elevation, false, eye + ray * 30.0, 1.15, uncertainty, ElevationSource.DEM,
    )
}
