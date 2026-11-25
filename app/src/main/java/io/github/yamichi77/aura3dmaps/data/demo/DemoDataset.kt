package io.github.yamichi77.aura3dmaps.data.demo

import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.InputStream

class DemoDataset(private val openAsset: (String) -> InputStream?) {
    internal fun open(relativePath: String): InputStream? = openAsset("$TOKYO_DIRECTORY/$relativePath")

    companion object {
        val TOKYO_CENTER = LatLng(35.6812, 139.7671)
        const val TOKYO_DIRECTORY = "demo/tokyo_station"
        internal const val TOKYO_TOWER_ID = "osm:relation:4247312"
        internal const val TOKYO_SKYTREE_ID = "osm:way:288269147"
        internal val TOKYO_AR_LANDMARK_IDS = setOf(TOKYO_TOWER_ID, TOKYO_SKYTREE_ID)
    }
}
