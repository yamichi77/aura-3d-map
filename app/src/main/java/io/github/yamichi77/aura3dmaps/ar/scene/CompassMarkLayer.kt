package io.github.yamichi77.aura3dmaps.ar.scene

import androidx.xr.runtime.Session
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.scene
import io.github.yamichi77.aura3dmaps.ar.ArProjectionFrame
import io.github.yamichi77.aura3dmaps.ar.ArUiPlacement
import io.github.yamichi77.aura3dmaps.ar.CompassMark
import io.github.yamichi77.aura3dmaps.ar.Vec3
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshPalette
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec2
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh
import io.github.yamichi77.aura3dmaps.diorama.scene.MeshLayerEntity
import io.github.yamichi77.aura3dmaps.diorama.scene.pack
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Static glyphs and dots use mesh entities, leaving the panel budget for the interactive UI. */
internal class CompassMarkLayer(private val session: Session) {
    private val scene = session.scene
    private val root = Entity.create(session, "AR compass marks", parent = scene.activitySpace).apply { setEnabled(false) }
    private val marks = CompassMark.all.associateWith { MeshLayerEntity(session, root) }
    private var origin: LatLng? = null
    private var eye = Vec3.ZERO
    private var northOffset: Double? = null

    val visibleEntities: Map<String, Entity>
        get() = marks.mapNotNull { (mark, layer) ->
            layer.entity?.takeIf { it.isEnabled() }?.let { mark.label to it }
        }.toMap()

    suspend fun initialize() {
        for ((mark, layer) in marks) layer.replace(compassGlyph(mark.label).pack(false))
    }

    fun update(frame: ArProjectionFrame?) {
        val ready = marks.values.all { it.entity != null }
        if (ready && frame != null) {
            val input = frame.input
            val moved = origin?.let { GeoMath.distanceMeters(it, input.position) >= 5.0 } ?: true
            if (moved) {
                origin = input.position
                eye = input.eye
            }
            val offset = input.north.offsetDegrees
            if (moved || offset != northOffset) {
                northOffset = offset
                for ((mark, layer) in marks) {
                    layer.entity?.setPose(session.toActivityPose(ArUiPlacement.compass(eye, mark, offset)))
                }
            }
        } else if (frame == null) {
            origin = null
            northOffset = null
        }
        val active = ready && frame != null
        if (root.isEnabled(includeParents = false) != active) root.setEnabled(active)
    }

    fun dispose() {
        marks.values.forEach(MeshLayerEntity::dispose)
        root.parent = null
    }
}

private fun compassGlyph(label: String) = mesh {
    val color = if (label == "N") MeshPalette.magenta else MeshPalette.cyan
    val leftTop = Vec2(-0.25, 0.29)
    val rightTop = Vec2(0.25, 0.29)
    val leftBottom = Vec2(-0.25, -0.19)
    val rightBottom = Vec2(0.25, -0.19)
    val leftMiddle = Vec2(-0.25, 0.05)
    val rightMiddle = Vec2(0.25, 0.05)
    val paths = when (label) {
        "N" -> listOf(listOf(leftBottom, leftTop, rightBottom, rightTop))
        "E" -> listOf(listOf(rightTop, leftTop, leftBottom, rightBottom), listOf(leftMiddle, rightMiddle))
        "S" -> listOf(listOf(rightTop, leftTop, leftMiddle, rightMiddle, rightBottom, leftBottom))
        "W" -> listOf(listOf(leftTop, Vec2(-0.17, -0.19), Vec2(0.0, 0.05), Vec2(0.17, -0.19), rightTop))
        else -> emptyList()
    }
    if (paths.isEmpty()) {
        repeat(12) { index ->
            val a = 2 * PI * index / 12
            val b = 2 * PI * (index + 1) / 12
            triangle(Vec3.ZERO, Vec3(0.12 * cos(a), 0.12 * sin(a), 0.0),
                Vec3(0.12 * cos(b), 0.12 * sin(b), 0.0), color)
        }
    } else {
        for (path in paths + listOf(listOf(Vec2(0.0, -0.35), Vec2(0.0, -0.65)))) {
            for ((start, end) in path.zipWithNext()) {
                val delta = end - start
                val side = Vec2(-delta.y, delta.x) * (0.065 / delta.length())
                fun vertex(point: Vec2) = Vec3(point.x, point.y, 0.0)
                quad(vertex(start - side), vertex(end - side), vertex(end + side), vertex(start + side), color)
            }
        }
    }
}
