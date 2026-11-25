package io.github.yamichi77.aura3dmaps.ar.scene

import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshPalette
import io.github.yamichi77.aura3dmaps.diorama.geometry.PinMesher
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh
import io.github.yamichi77.aura3dmaps.diorama.scene.MeshLayerEntity
import io.github.yamichi77.aura3dmaps.diorama.scene.pack
import io.github.yamichi77.aura3dmaps.diorama.scene.toVector3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.hypot

internal enum class PinFlightKind(val durationMillis: Long) { PLACED(600), MODE(900) }

internal data class FlightPath(
    val start: Vec3,
    val end: Vec3,
    val kind: PinFlightKind,
    val fromScale: Double = 1.0,
    val toScale: Double = 1.0,
) {
    fun sample(elapsedMillis: Long): FlightFrame {
        val fraction = (elapsedMillis / kind.durationMillis.toDouble()).coerceIn(0.0, 1.0)
        val t = if (kind == PinFlightKind.MODE) fraction * fraction * (3 - 2 * fraction) else fraction
        return FlightFrame(start + (end - start) * t, fromScale + (toScale - fromScale) * t, fraction >= 1.0)
    }
}

internal data class FlightFrame(val position: Vec3, val scale: Double, val done: Boolean)

internal fun tableToPerception(tablePose: Pose, local: Vector3) =
    tablePose.translation + tablePose.transformVector(local)

/** Geometry is reused during each launch. Only pose, scale and alpha move on the frame clock. */
internal class PinFlight(private val session: Session, private val vertexColors: Boolean) {
    private val scene = session.scene
    private val parent = Entity.create(session, "AR flights", parent = scene.activitySpace)
    private val materials = MeshLayerEntity.Materials(session)

    suspend fun prepare(path: FlightPath): MeshLayerEntity {
        val data = if (path.kind == PinFlightKind.MODE) crystal else streak
        val packed = withContext(Dispatchers.Default) { data.pack(vertexColors) }
        val layer = MeshLayerEntity(session, parent, materials)
        try {
            layer.replace(packed, scene.perceptionSpace.transformPoseTo(pose(path, path.start), parent))
            layer.entity?.setEnabled(false)
            return layer
        } catch (error: Throwable) {
            layer.dispose()
            throw error
        }
    }

    fun update(layer: MeshLayerEntity, path: FlightPath, frame: FlightFrame, walking: Boolean) {
        layer.entity?.let {
            it.setPose(scene.perceptionSpace.transformPoseTo(pose(path, frame.position), parent))
            it.setScale(frame.scale.toFloat())
            it.setAlpha(if (walking) 0.30f else 1f)
            if (!it.isEnabled(includeParents = false)) it.setEnabled(true)
        }
    }

    private fun pose(path: FlightPath, at: Vec3): Pose {
        if (path.kind == PinFlightKind.MODE) return Pose(at.toVector3())
        val delta = path.end - path.start
        val yaw = Math.toDegrees(atan2(-delta.z, delta.x)).toFloat()
        val rise = Math.toDegrees(atan2(delta.y, hypot(delta.x, delta.z))).toFloat()
        val rotation = Quaternion.fromAxisAngle(Vector3.Up, yaw) *
            Quaternion.fromAxisAngle(Vector3(0f, 0f, 1f), rise)
        return Pose(at.toVector3(), rotation)
    }

    fun dispose() = parent.dispose()

    private companion object {
        val crystal by lazy { PinMesher.headMesh(MeshPalette.cyan) }
        val streak by lazy {
            mesh {
                val amber = MeshPalette.amber
                crossStrip(Vec3(-0.28, 0.0, 0.0), Vec3.ZERO, 0.022, amber.withAlpha(0.0), amber)
                crossStrip(Vec3.ZERO, Vec3(-0.28, 0.0, 0.0), 0.022, amber, amber.withAlpha(0.0))
            }
        }
    }
}
