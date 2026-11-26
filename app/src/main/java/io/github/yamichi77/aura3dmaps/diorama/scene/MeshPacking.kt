package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.diorama.geometry.Bounds3
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshData
import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

private const val SAFETY_ALPHA_LIMIT = 0.30f
private val safetyAlphaByteLimit = (SAFETY_ALPHA_LIMIT * 255f).toInt()

internal data class PackedMesh(
    val vertices: ByteBuffer,
    val indices: ByteBuffer,
    val vertexCount: Int,
    val indexCount: Int,
    val stride: Int,
    val bounds: Bounds3,
    val materialColor: Rgba,
    val hasVertexColors: Boolean,
)

internal fun MeshData.pack(useVertexColors: Boolean, fallbackAlphaLimit: Float = 1f): PackedMesh? {
    if (indices.isEmpty()) return null
    val stride = 3 * Float.SIZE_BYTES + if (useVertexColors) 4 else 0
    val vertices = directBuffer(vertexCount * stride)
    val indexBytes = directBuffer(indices.size * Int.SIZE_BYTES)
    val totals = FloatArray(4)
    for (vertex in 0 until vertexCount) {
        val position = vertex * 3
        vertices.putFloat(positions[position]).putFloat(positions[position + 1]).putFloat(positions[position + 2])
        for (channel in 0 until 4) {
            val value = colors[vertex * 4 + channel]
            if (useVertexColors) {
                // PLAN §8 caps the table surface and dimmed AR dots at 30% opacity.
                val byteLimit = if (channel == 3 && value <= SAFETY_ALPHA_LIMIT) safetyAlphaByteLimit else 255
                vertices.put((value * 255f).roundToInt().coerceIn(0, byteLimit).toByte())
            } else {
                totals[channel] += value
            }
        }
    }
    for (index in indices) indexBytes.putInt(index)
    val material = if (useVertexColors) Rgba(1f, 1f, 1f) else Rgba(
        totals[0] / vertexCount, totals[1] / vertexCount, totals[2] / vertexCount,
        (totals[3] / vertexCount).coerceAtMost(fallbackAlphaLimit),
    )
    vertices.flip()
    indexBytes.flip()
    return PackedMesh(vertices, indexBytes, vertexCount, indices.size, stride, bounds(), material, useVertexColors)
}

private fun directBuffer(size: Int) = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
