package io.github.yamichi77.aura3dmaps.data.model

import io.github.yamichi77.aura3dmaps.geo.LatLng
import org.junit.Assert.assertEquals
import org.junit.Test

class MapFeaturesTest {
    @Test
    fun mergesEachFeatureKindByIdAndKeepsTheFirstOccurrence() {
        val point = LatLng(0.0, 0.0)
        val outline = listOf(point)
        val first = MapFeatures(
            buildings = listOf(BuildingFeature(1, outline, 12.0, null, null, null, null)),
            roads = listOf(RoadFeature(1, RoadClass.MAJOR, outline)),
            rails = listOf(RailFeature(1, outline)),
            areas = listOf(AreaFeature(1, AreaKind.WATER, outline)),
            pois = listOf(Poi("osm:way/1", "Synthetic", point, PoiCategory.BUILDING,
                12.0, false, null, 0.5, source = PoiSource.OSM)),
        )
        val second = MapFeatures(
            buildings = listOf(first.buildings.single().copy(heightMeters = 30.0)),
            roads = listOf(first.roads.single().copy(roadClass = RoadClass.MINOR)),
            rails = listOf(first.rails.single().copy(points = emptyList())),
            areas = listOf(first.areas.single().copy(kind = AreaKind.PARK)),
            pois = listOf(first.pois.single().copy(name = "Duplicate")),
        )
        assertEquals(first, first + second)
        val newRail = RailFeature(2, outline)
        val newPoi = first.pois.single().copy(id = "osm:node/1")
        val combined = first + second.copy(rails = second.rails + newRail, pois = second.pois + newPoi)
        assertEquals(first.copy(rails = first.rails + newRail, pois = first.pois + newPoi), combined)
    }
}
