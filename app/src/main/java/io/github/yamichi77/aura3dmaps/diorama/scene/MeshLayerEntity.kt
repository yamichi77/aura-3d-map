package io.github.yamichi77.aura3dmaps.diorama.scene

import androidx.xr.runtime.Session
import androidx.xr.runtime.math.BoundingBox
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.runtime.math.Vector4
import androidx.xr.scenecore.AlphaMode
import androidx.xr.scenecore.ByteBufferRegion
import androidx.xr.scenecore.CustomMesh
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.KhronosUnlitMaterial
import androidx.xr.scenecore.MeshBuffer
import androidx.xr.scenecore.MeshEntity
import androidx.xr.scenecore.MeshSubsetTopology
import androidx.xr.scenecore.VertexAttribute
import androidx.xr.scenecore.VertexAttributeType
import androidx.xr.scenecore.VertexLayout
import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3

/** Main-thread SceneCore adapter. Byte buffers and bounds are prepared on a worker. */
internal class MeshLayerEntity(
    private val session: Session,
    private val parent: Entity,
    private val materials: Materials = Materials(session),
) {
    var entity: MeshEntity? = null
        private set

    suspend fun replace(data: PackedMesh?, pose: Pose = Pose.Identity): Long {
        val material = data?.let { materials.get(it.materialColor) }
        val start = System.nanoTime()
        val replacement = if (data != null && material != null) create(data, pose, material) else null
        entity?.dispose()
        entity = replacement
        return System.nanoTime() - start
    }

    private fun create(data: PackedMesh, pose: Pose, material: KhronosUnlitMaterial): MeshEntity {
        // Buffer, subset and padded bounds follow aura-walk-info/spatial/SpatialMarkMesh.kt.
        val buffer = MeshBuffer.createDynamic(
            session, if (data.hasVertexColors) colorLayout else positionLayout,
            data.vertexCount, data.indexCount, listOf(ByteBufferRegion(data.vertices, 0, data.vertices.limit())),
            ByteBufferRegion(data.indices, 0, data.indices.limit()),
        )
        val min = data.bounds.min.toVector3()
        val max = data.bounds.max.toVector3()
        val mesh = CustomMesh.BuilderFromMeshBuffer(session, buffer)
            .addSubset(MeshSubsetTopology.TRIANGLES, 0, data.indexCount)
            .setBounds(BoundingBox.fromMinMax(min - padding, max + padding))
            .build()
        return MeshEntity.create(session, mesh, listOf(material), pose = pose, parent = parent)
    }

    fun dispose() {
        // Closing native rendering resources at Activity teardown caused SIGBUS in SpatialMarkMesh.kt.
        entity?.dispose()
        entity = null
    }

    internal class Materials(private val session: Session) {
        private var white: KhronosUnlitMaterial? = null

        suspend fun get(color: Rgba): KhronosUnlitMaterial {
            val isWhite = color == Rgba(1f, 1f, 1f)
            if (isWhite) white?.let { return it }
            return KhronosUnlitMaterial.create(session, AlphaMode.BLEND).apply {
                setBaseColorFactor(Vector4(color.red, color.green, color.blue, color.alpha))
                if (isWhite) white = this
            }
        }
    }

    private companion object {
        val padding = Vector3(0.001f, 0.001f, 0.001f)
        val positionLayout = VertexLayout.Builder().addAttribute(VertexAttribute.POSITION, VertexAttributeType.FLOAT3)
            .build()
        val colorLayout = VertexLayout.Builder().addAttribute(VertexAttribute.POSITION, VertexAttributeType.FLOAT3)
            .addAttribute(VertexAttribute.COLOR, VertexAttributeType.UBYTE4_NORM).build()
    }
}

internal fun Vec3.toVector3() = Vector3(x.toFloat(), y.toFloat(), z.toFloat())
internal fun Vector3.toVec3() = Vec3(x.toDouble(), y.toDouble(), z.toDouble())
