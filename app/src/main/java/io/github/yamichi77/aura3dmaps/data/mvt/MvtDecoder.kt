package io.github.yamichi77.aura3dmaps.data.mvt

import java.util.zip.GZIPInputStream

internal data class MvtPoint(val x: Int, val y: Int)
internal enum class MvtType { POINT, LINE, POLYGON }
internal data class MvtFeature(
    val id: ULong?,
    val index: Int,
    val type: MvtType,
    val tags: Map<String, Any>,
    val paths: List<List<MvtPoint>>,
)

internal data class MvtLayer(val name: String, val extent: Int, val features: List<MvtFeature>)

internal object MvtDecoder {
    fun decode(bytes: ByteArray, layers: Set<String>? = null): List<MvtLayer> {
        val data = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
        } else bytes
        return buildList {
            val tile = Pbf(data)
            tile.fields { field ->
                if (field == 26) readLayer(tile.message(), layers)?.let { add(it) } else tile.skip(field)
            }
        }
    }

    private fun readLayer(pbf: Pbf, layers: Set<String>?): MvtLayer? {
        var name = ""
        var extent = 4096
        var version = 1L
        val features = mutableListOf<Pbf>()
        val keys = mutableListOf<String>()
        val values = mutableListOf<Any?>()
        pbf.fields { field ->
            when (field) {
                10 -> {
                    name = pbf.string()
                    if (layers != null && name !in layers) return null
                }
                18 -> features += pbf.message()
                26 -> keys += pbf.string()
                34 -> values += readValue(pbf.message())
                40 -> extent = pbf.varint().toInt()
                120 -> version = pbf.varint()
                else -> pbf.skip(field)
            }
        }
        require(name.isNotEmpty() && extent > 0) { "Invalid MVT layer" }
        if (version != 2L) return null
        return MvtLayer(name, extent, features.mapIndexedNotNull { index, feature ->
            readFeature(feature, index, keys, values)
        })
    }

    private fun readValue(pbf: Pbf): Any? {
        var value: Any? = null
        pbf.fields { field ->
            when (field) {
                10 -> value = pbf.string()
                21 -> value = Float.fromBits(pbf.fixed(4).toInt())
                25 -> value = Double.fromBits(pbf.fixed(8))
                32 -> value = pbf.varint()
                40 -> value = pbf.varint().toULong()
                48 -> value = zigzag(pbf.varint())
                56 -> value = pbf.varint() != 0L
                else -> pbf.skip(field)
            }
        }
        return value
    }

    private fun readFeature(pbf: Pbf, index: Int, keys: List<String>, values: List<Any?>): MvtFeature? {
        var id: ULong? = null
        var type = 0
        val tags = mutableListOf<Int>()
        val geometry = mutableListOf<Int>()
        pbf.fields { field ->
            when (field) {
                8 -> id = pbf.varint().toULong()
                16 -> tags.add(pbf.varint().toInt())
                18 -> pbf.message().readPacked(tags)
                24 -> type = pbf.varint().toInt()
                32 -> geometry.add(pbf.varint().toInt())
                34 -> pbf.message().readPacked(geometry)
                else -> pbf.skip(field)
            }
        }
        val kind = MvtType.entries.getOrNull(type - 1) ?: return null
        require(tags.size % 2 == 0) { "Unpaired MVT tag" }
        val properties = buildMap {
            for (i in tags.indices step 2) {
                val key = keys[tags[i]]
                values[tags[i + 1]]?.let { put(key, it) }
            }
        }
        return MvtFeature(id, index, kind, properties, paths(kind, geometry))
    }

    private fun paths(type: MvtType, geometry: List<Int>): List<List<MvtPoint>> = buildList {
        var cursor = 0
        var x = 0
        var y = 0
        var path = mutableListOf<MvtPoint>()
        while (cursor < geometry.size) {
            val command = geometry[cursor++]
            val count = command ushr 3
            require(count > 0) { "Empty MVT geometry command" }
            when (command and 7) {
                1, 2 -> {
                    val move = command and 7 == 1
                    require(count <= (geometry.size - cursor) / 2) { "Truncated MVT geometry" }
                    if (move && type != MvtType.POINT) {
                        require(count == 1 && (path.isEmpty() || type == MvtType.LINE))
                        if (path.size >= 2) add(path)
                        path = mutableListOf()
                    } else if (!move) {
                        require(type != MvtType.POINT && path.isNotEmpty())
                    }
                    repeat(count) {
                        x += zigzag(geometry[cursor++].toUInt().toLong()).toInt()
                        y += zigzag(geometry[cursor++].toUInt().toLong()).toInt()
                        val point = MvtPoint(x, y)
                        if (type == MvtType.POINT) add(listOf(point)) else path += point
                    }
                }
                7 -> {
                    require(type == MvtType.POLYGON && count == 1 && path.size >= 3)
                    if (path.first() == path.last()) path.removeAt(path.lastIndex)
                    // Positive area is clockwise in MVT's y-down coordinates.
                    if (path.size >= 3 && path.indices.sumOf { i -> path[i].cross(path[(i + 1) % path.size]) } > 0) {
                        add(path)
                    }
                    path = mutableListOf()
                }
                else -> error("Unknown MVT geometry command")
            }
        }
        if (type == MvtType.LINE && path.size >= 2) add(path)
        if (type == MvtType.POLYGON) require(path.isEmpty()) { "Unclosed MVT polygon" }
    }

    private fun zigzag(value: Long) = (value ushr 1) xor -(value and 1)
}

internal fun MvtPoint.cross(other: MvtPoint): Double = x.toDouble() * other.y - y.toDouble() * other.x

private class Pbf(private val bytes: ByteArray, private var position: Int = 0, private val end: Int = bytes.size) {
    inline fun fields(read: (Int) -> Unit) {
        while (position < end) {
            val tag = varint().toInt()
            require(tag ushr 3 != 0) { "Invalid protobuf field" }
            read(tag)
        }
    }

    fun varint(): Long {
        var value = 0L
        for (index in 0..9) {
            val part = byte()
            require(index < 9 || part <= 1) { "Varint overflow" }
            value = value or ((part and 127).toLong() shl (index * 7))
            if (part < 128) return value
        }
        error("Unterminated varint")
    }

    fun readPacked(values: MutableList<Int>) {
        while (position < end) values += varint().toInt()
    }

    fun fixed(size: Int): Long {
        var value = 0L
        repeat(size) { value = value or (byte().toLong() shl (it * 8)) }
        return value
    }

    fun message(): Pbf {
        val start = positionAfterLength()
        return Pbf(bytes, start, position)
    }

    fun string(): String {
        val start = positionAfterLength()
        return bytes.decodeToString(start, position)
    }

    fun skip(tag: Int) {
        when (tag and 7) {
            0 -> varint()
            1 -> advance(8)
            2 -> positionAfterLength()
            5 -> advance(4)
            else -> error("Unsupported protobuf wire type")
        }
    }

    private fun positionAfterLength(): Int {
        val length = varint()
        require(length in 0L..(end - position).toLong()) { "Invalid protobuf length" }
        return advance(length.toInt())
    }

    private fun advance(count: Int): Int {
        require(count <= end - position) { "Truncated protobuf field" }
        val start = position
        position += count
        return start
    }

    private fun byte() = bytes[advance(1)].toInt() and 255
}
