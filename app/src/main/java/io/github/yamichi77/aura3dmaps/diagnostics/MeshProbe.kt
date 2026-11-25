package io.github.yamichi77.aura3dmaps.diagnostics

import android.util.Log
import androidx.compose.runtime.withFrameNanos
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.InteractableComponent
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshData
import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh
import io.github.yamichi77.aura3dmaps.diorama.scene.MeshLayerEntity
import io.github.yamichi77.aura3dmaps.diorama.scene.awaitTrackedHead
import io.github.yamichi77.aura3dmaps.diorama.scene.pack
import io.github.yamichi77.aura3dmaps.diorama.scene.toVec3
import io.github.yamichi77.aura3dmaps.diorama.scene.yawPose
import io.github.yamichi77.aura3dmaps.heading.HeadPose
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun runMeshProbe(session: Session, headPoses: StateFlow<HeadPose?>, useVertexColors: Boolean) {
    val scene = session.scene
    val head = headPoses.awaitTrackedHead()
    val pose = if (head == null) Pose.Identity else scene.perceptionSpace.transformPoseTo(
        yawPose(checkNotNull(head.yawDegrees), checkNotNull(head.perceptionPosition).toVec3()), scene.activitySpace,
    )
    val root = Entity.create(session, "meshprobe", pose, scene.activitySpace)
    val materials = MeshLayerEntity.Materials(session)
    var panelsCreated = false
    var stress = "FAIL"
    var rebuilds = 0
    var events = 0
    var attached = false
    try {
        withTimeoutOrNull(30_000) {
            fun layer() = MeshLayerEntity(session, root, materials)
            val (gradient, blue) = withContext(Dispatchers.Default) {
                quad(Rgba(1f, 0f, 0f), Rgba(0f, 1f, 0f)).pack(true) to
                    quad(Rgba(0f, 0f, 1f), Rgba(0f, 0f, 1f)).pack(false)
            }
            val materialOnlyCreated = probePhase("materialColor") {
                layer().replace(blue, Pose(Vector3(0.21f, 0.12f, -1.2f)))
            }
            panelsCreated = probePhase("vertexColor") {
                layer().replace(gradient, Pose(Vector3(-0.21f, 0.12f, -1.2f)))
            }
            Log.i(PROBE_TAG, "meshprobe vertexColor created=$panelsCreated materialOnlyCreated=$materialOnlyCreated")
            val stressUsesVertexColors = useVertexColors && panelsCreated
            probePhase("interactable") {
                val target = layer()
                target.replace(withContext(Dispatchers.Default) { cube().pack(false) },
                    Pose(Vector3(0f, 0.12f, -1.15f)))
                val interaction = InteractableComponent.create(session) { event ->
                    events++
                    Log.i(PROBE_TAG, "meshprobe interactable action=${event.action} " +
                        "origin=${event.origin} direction=${event.direction}")
                }
                attached = checkNotNull(target.entity).addComponent(interaction)
            }
            Log.i(PROBE_TAG, "meshprobe interactable attached=$attached")
            val stressLayer = layer()
            val gridPose = Pose(Vector3(0f, -0.18f, -1.2f))
            probePhase("stress") {
                val data = withContext(Dispatchers.Default) { grid(250, 140).pack(stressUsesVertexColors) }
                stressLayer.replace(data, gridPose)
                val (_, frame) = FrameStats().measure { delay(10_000) }
                stress = if (frame.count > 0 && frame.p95 <= 14) "PASS" else "FAIL"
                Log.i(PROBE_TAG, "meshprobe stress triangles=70000 ${frame.logFields()} $stress")
            }
            stressLayer.dispose()
            val times = mutableListOf<Double>()
            probePhase("rebuild") {
                val data = withContext(Dispatchers.Default) { grid(100, 50).pack(stressUsesVertexColors) }
                val rebuilt = layer()
                repeat(20) {
                    withFrameNanos { }
                    times += rebuilt.replace(data, gridPose) / 1_000_000.0
                    rebuilds++
                }
                rebuilt.dispose()
            }
            if (times.isNotEmpty()) {
                val sorted = times.sorted()
                val median = (sorted[sorted.lastIndex / 2] + sorted[sorted.size / 2]) / 2
                Log.i(PROBE_TAG, String.format(Locale.ROOT,
                    "meshprobe rebuild triangles=10000 count=%d median=%.2f max=%.2f %s",
                    rebuilds, median, sorted.last(), if (rebuilds == 20 && sorted.last() <= 8) "PASS" else "FAIL"))
            }
            awaitCancellation()
        }
    } finally {
        root.dispose()
        Log.i(PROBE_TAG, "meshprobe done vertexColorCreated=$panelsCreated stress=$stress " +
            "rebuilds=$rebuilds interactableAttached=$attached inputEvents=$events")
    }
}

private suspend fun probePhase(name: String, block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Log.w(PROBE_TAG, "meshprobe $name FAIL error=${error.javaClass.simpleName}", error)
    false
}

private fun quad(left: Rgba, right: Rgba): MeshData = mesh {
    val a = vertex(Vec3(-0.14, -0.09, 0.0), left)
    val b = vertex(Vec3(0.14, -0.09, 0.0), right)
    val c = vertex(Vec3(0.14, 0.09, 0.0), right)
    val d = vertex(Vec3(-0.14, 0.09, 0.0), left)
    quad(a, b, c, d)
}

private fun grid(columns: Int, rows: Int): MeshData = mesh {
    val teal = Rgba(0.25f, 0.95f, 1f, 0.45f)
    for (row in 0..rows) for (column in 0..columns) {
        val x = (column.toDouble() / columns - 0.5) * 0.68
        val y = (row.toDouble() / rows - 0.5) * 0.21
        val z = if ((row + column) % 2 == 0) 0.0 else 0.001
        vertex(Vec3(x, y, z), teal)
    }
    for (row in 0 until rows) for (column in 0 until columns) {
        val a = row * (columns + 1) + column
        val d = a + columns + 1
        quad(a, a + 1, d + 1, d)
    }
}

private fun cube(): MeshData = mesh {
    val size = 0.034
    val color = Rgba(1f, 0.76f, 0.31f, 0.8f)
    for (z in listOf(-size, size)) {
        vertex(Vec3(-size, -size, z), color)
        vertex(Vec3(size, -size, z), color)
        vertex(Vec3(size, size, z), color)
        vertex(Vec3(-size, size, z), color)
    }
    quad(0, 3, 2, 1)
    quad(4, 5, 6, 7)
    quad(0, 4, 7, 3)
    quad(1, 2, 6, 5)
    quad(0, 1, 5, 4)
    quad(3, 7, 6, 2)
}
