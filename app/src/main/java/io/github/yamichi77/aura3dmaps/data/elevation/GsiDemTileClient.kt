package io.github.yamichi77.aura3dmaps.data.elevation

import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.requestBytes
import io.github.yamichi77.aura3dmaps.data.userAgent
import io.github.yamichi77.aura3dmaps.geo.TileKey
import java.net.URL

fun interface DemTileSource {
    /** Returns null for a confirmed missing tile. Other failures can be retried by the caller. */
    suspend fun fetch(key: TileKey): ByteArray?
}

class GsiDemTileClient(versionName: String) : DemTileSource {
    private val userAgent = userAgent(versionName)

    override suspend fun fetch(key: TileKey): ByteArray? {
        require(key.z == 14)
        val url = URL("https://cyberjapandata.gsi.go.jp/xyz/dem_png/14/${key.x}/${key.y}.png")
        return try {
            requestBytes(url, userAgent)
        } catch (e: HttpStatusException) {
            if (e.status == 404) null else throw e
        }
    }
}
