package io.github.yamichi77.aura3dmaps.data.elevation

import android.graphics.BitmapFactory

class DemGrid internal constructor(private val samples: IntArray) {
    fun elevation(x: Int, y: Int): Double? {
        require(x in 0 until DemDecoder.TILE_SIZE && y in 0 until DemDecoder.TILE_SIZE)
        val value = samples[y * DemDecoder.TILE_SIZE + x]
        return if (value == Int.MIN_VALUE) null else value * 0.01
    }
}

object DemDecoder {
    const val TILE_SIZE = 256

    fun decode(argb: IntArray): DemGrid {
        require(argb.size == TILE_SIZE * TILE_SIZE)
        return DemGrid(IntArray(argb.size) { index ->
            val rgb = argb[index] and 0xFFFFFF
            when {
                rgb < 0x800000 -> rgb
                rgb == 0x800000 -> Int.MIN_VALUE
                else -> rgb - 0x1000000
            }
        })
    }
}

internal fun decodeAndroidDem(png: ByteArray): DemGrid? {
    val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
    try {
        val size = DemDecoder.TILE_SIZE
        if (bitmap.width != size || bitmap.height != size) return null
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        return DemDecoder.decode(pixels)
    } finally {
        bitmap.recycle()
    }
}
