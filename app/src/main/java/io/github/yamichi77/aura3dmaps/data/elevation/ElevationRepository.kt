package io.github.yamichi77.aura3dmaps.data.elevation

import io.github.yamichi77.aura3dmaps.data.coordinates
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.data.optionalData
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.geo.TileKey
import io.github.yamichi77.aura3dmaps.geo.TileMath
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.floor

class ElevationRepository(
    private val filesDir: File,
    private val client: DemTileSource,
    private val decodePng: (ByteArray) -> DemGrid? = ::decodeAndroidDem,
    private val isOnline: () -> Boolean = { true },
    private val demoDataset: DemoDataset? = null,
) {
    private val mutex = Mutex()
    private val memory = LinkedHashMap<Pair<TileKey, Boolean>, DemGrid?>(16, 0.75f, true)

    suspend fun groundElevation(p: LatLng, demo: Boolean = false): Double? = withContext(Dispatchers.IO) {
        if (coordinates(p.lat, p.lng) == null) return@withContext null
        val (x, y) = TileMath.worldPixels(p, ZOOM, SIZE)
        val left = floor(x).toInt()
        val top = floor(y).toInt()
        val dx = x - left
        val dy = y - top
        val xs = if (dx == 0.0) listOf(left to 1.0) else listOf(left to 1.0 - dx, left + 1 to dx)
        val ys = if (dy == 0.0) listOf(top to 1.0) else listOf(top to 1.0 - dy, top + 1 to dy)
        val tiles = mutableMapOf<TileKey, DemGrid>()
        var elevation = 0.0
        for ((py, wy) in ys) {
            for ((px, wx) in xs) {
                val key = TileKey(ZOOM, (px / SIZE) % (1 shl ZOOM), py / SIZE)
                val tile = tiles[key] ?: loadTile(key, demo)?.also { tiles[key] = it } ?: return@withContext null
                val value = tile.elevation(px % SIZE, py % SIZE) ?: return@withContext null
                elevation += value * wx * wy
            }
        }
        elevation
    }

    private suspend fun loadTile(key: TileKey, demo: Boolean): DemGrid? = mutex.withLock {
        val request = key to demo
        if (memory.containsKey(request)) return@withLock memory[request]

        fun remember(grid: DemGrid?): DemGrid? {
            memory[request] = grid
            if (memory.size > 16) memory.remove(memory.keys.first())
            return grid
        }
        val path = "dem/14/${key.x}_${key.y}.png"
        if (demo) {
            optionalData { demoDataset?.open(path)?.use { decodePng(it.readBytes()) } }?.let {
                return@withLock remember(it)
            }
        }
        val file = File(filesDir, path)
        if (file.isFile) {
            optionalData { decodePng(file.readBytes()) }?.let { return@withLock remember(it) }
        }
        val missing = File(filesDir, "$path.missing")
        if (missing.isFile) return@withLock remember(null)
        if (!isOnline()) return@withLock null

        // Distinguish a confirmed 404 from a connection or decoding failure.
        val png = try {
            client.fetch(key)
        } catch (_: IOException) {
            return@withLock null
        }
        if (png == null) {
            optionalData { missing.writeAtomically { } }
            return@withLock remember(null)
        }
        val grid = optionalData { decodePng(png) } ?: return@withLock null
        optionalData { file.writeAtomically { it.writeBytes(png) } }
        remember(grid)
    }

    private companion object {
        const val ZOOM = 14
        const val SIZE = DemDecoder.TILE_SIZE
    }
}
