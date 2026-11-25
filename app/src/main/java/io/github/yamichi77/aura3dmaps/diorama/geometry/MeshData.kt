package io.github.yamichi77.aura3dmaps.diorama.geometry

import kotlin.math.hypot

data class Vec2(val x: Double, val y: Double) {
    operator fun plus(other: Vec2) = Vec2(x + other.x, y + other.y)
    operator fun minus(other: Vec2) = Vec2(x - other.x, y - other.y)
    operator fun times(scale: Double) = Vec2(x * scale, y * scale)
    fun length(): Double = hypot(x, y)
    fun dot(other: Vec2): Double = x * other.x + y * other.y
    fun cross(other: Vec2): Double = x * other.y - y * other.x
    fun atHeight(height: Double) = Vec3(x, height, y)
}

data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scale: Double) = Vec3(x * scale, y * scale, z * scale)
    fun dot(other: Vec3): Double = x * other.x + y * other.y + z * other.z
    fun cross(other: Vec3) = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )
    fun length(): Double = kotlin.math.sqrt(dot(this))

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
    }
}

data class Rgba(val red: Float, val green: Float, val blue: Float, val alpha: Float = 1f) {
    fun withAlpha(alpha: Double) = copy(alpha = alpha.toFloat())
    fun fade(factor: Double) = withAlpha(alpha * factor)

    companion object {
        fun rgb(hex: Int) = Rgba(
            (hex shr 16 and 255) / 255f,
            (hex shr 8 and 255) / 255f,
            (hex and 255) / 255f,
        )
    }
}

// UI.md §1. The geometry stays usable on the JVM without Compose color types.
internal object MeshPalette {
    val core = Rgba.rgb(0xE0F7FF)
    val cyan = Rgba.rgb(0x7FDBFF)
    val teal = Rgba.rgb(0x9FE1CB)
    val blue = Rgba.rgb(0xB5D4F4)
    val water = Rgba.rgb(0x6FA8FF)
    val green = Rgba.rgb(0x7FFFB0)
    val amber = Rgba.rgb(0xFFC66E)
    val magenta = Rgba.rgb(0xFF7AD9)
    val violet = Rgba.rgb(0xC9A7FF)
    val highRoof = Rgba.rgb(0xF4FDFF)
}

data class Bounds3(val min: Vec3, val max: Vec3)

class MeshData(
    val positions: FloatArray,
    val colors: FloatArray,
    val indices: IntArray,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    fun bounds(): Bounds3 {
        if (positions.isEmpty()) return Bounds3(Vec3.ZERO, Vec3.ZERO)
        val min = positions.copyOfRange(0, 3)
        val max = min.copyOf()
        for (index in 3 until positions.size) {
            val axis = index % 3
            min[axis] = minOf(min[axis], positions[index])
            max[axis] = maxOf(max[axis], positions[index])
        }
        return Bounds3(
            Vec3(min[0].toDouble(), min[1].toDouble(), min[2].toDouble()),
            Vec3(max[0].toDouble(), max[1].toDouble(), max[2].toDouble()),
        )
    }
}
