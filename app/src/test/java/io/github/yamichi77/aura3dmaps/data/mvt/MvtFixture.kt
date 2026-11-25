package io.github.yamichi77.aura3dmaps.data.mvt

import java.io.ByteArrayOutputStream

internal data class MvtFixtureFeature(
    val type: MvtType,
    val paths: List<List<MvtPoint>>,
    val tags: Map<String, Any> = emptyMap(),
    val id: ULong? = null,
)

internal fun mvtTile(vararg layers: ByteArray): ByteArray = pbf {
    for (layer in layers) bytes(3, layer)
}

internal fun mvtLayer(name: String, vararg features: MvtFixtureFeature, extent: Int = 4096): ByteArray = pbf {
    val keys = features.flatMap { it.tags.keys }.distinct()
    val values = features.flatMap { it.tags.values }.distinct()
    string(1, name)
    for (feature in features) {
        bytes(2, pbf {
            feature.id?.let { number(1, it.toLong()) }
            bytes(2, pbf {
                for ((key, value) in feature.tags) {
                    varint(keys.indexOf(key).toLong())
                    varint(values.indexOf(value).toLong())
                }
            })
            number(3, feature.type.ordinal + 1L)
            bytes(4, pbf {
                var cursor = MvtPoint(0, 0)
                fun point(next: MvtPoint) {
                    varint(zigzag(next.x - cursor.x))
                    varint(zigzag(next.y - cursor.y))
                    cursor = next
                }
                if (feature.type == MvtType.POINT) {
                    varint(feature.paths.size * 8L + 1)
                    feature.paths.forEach { point(it.single()) }
                } else for (path in feature.paths) {
                    varint(9)
                    point(path.first())
                    varint((path.size - 1) * 8L + 2)
                    path.drop(1).forEach(::point)
                    if (feature.type == MvtType.POLYGON) varint(15)
                }
            })
        })
    }
    for (key in keys) string(3, key)
    for (value in values) {
        bytes(4, pbf {
            when (value) {
                is String -> string(1, value)
                is Float -> fixed(2, value.toRawBits().toLong(), 4)
                is Double -> fixed(3, value.toRawBits(), 8)
                is Long -> number(4, value)
                is ULong -> number(5, value.toLong())
                is Int -> number(6, zigzag(value))
                is Boolean -> number(7, if (value) 1 else 0)
                else -> error("Unsupported fixture value $value")
            }
        })
    }
    number(5, extent.toLong())
    number(15, 2)
}

internal fun rectangle(left: Int, top: Int, right: Int, bottom: Int) =
    listOf(MvtPoint(left, top), MvtPoint(right, top), MvtPoint(right, bottom), MvtPoint(left, bottom))

internal fun mvtPoi(name: String, x: Int, y: Int, tags: Map<String, Any> = emptyMap(), id: ULong? = null) =
    MvtFixtureFeature(MvtType.POINT, listOf(listOf(MvtPoint(x, y))),
        mapOf("name" to name, "class" to "railway", "subclass" to "station") + tags, id)

private fun zigzag(value: Int) = ((value shl 1) xor (value shr 31)).toUInt().toLong()

private fun pbf(write: PbfWriter.() -> Unit) = PbfWriter().apply(write).toByteArray()

private class PbfWriter : ByteArrayOutputStream() {
    fun number(field: Int, value: Long) {
        varint((field shl 3).toLong())
        varint(value)
    }

    fun bytes(field: Int, value: ByteArray) {
        varint(((field shl 3) or 2).toLong())
        varint(value.size.toLong())
        write(value)
    }

    fun string(field: Int, value: String) = bytes(field, value.encodeToByteArray())

    fun fixed(field: Int, value: Long, size: Int) {
        varint(((field shl 3) or if (size == 4) 5 else 1).toLong())
        repeat(size) { write((value ushr (it * 8)).toInt()) }
    }

    fun varint(value: Long) {
        var rest = value
        while (rest and 127L != rest) {
            write((rest and 127).toInt() or 128)
            rest = rest ushr 7
        }
        write(rest.toInt())
    }
}
