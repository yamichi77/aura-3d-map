package io.github.yamichi77.aura3dmaps.diorama.scene

import io.github.yamichi77.aura3dmaps.diorama.geometry.Bounds3
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshData
import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
    val stride = (if (useVertexColors) 7 else 3) * Float.SIZE_BYTES
    val vertices = directBuffer(vertexCount * stride)
    val indexBytes = directBuffer(indices.size * Int.SIZE_BYTES)
    val totals = FloatArray(4)
    for (vertex in 0 until vertexCount) {
        val position = vertex * 3
        vertices.putFloat(positions[position]).putFloat(positions[position + 1]).putFloat(positions[position + 2])
        for (channel in 0 until 4) {
            val value = colors[vertex * 4 + channel]
            if (useVertexColors) vertices.putFloat(value) else totals[channel] += value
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
