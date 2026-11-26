package io.github.yamichi77.aura3dmaps.diorama.input

import io.github.yamichi77.aura3dmaps.diorama.geometry.Rgba
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.diorama.geometry.mesh

internal object PinHitBox {
    const val HALF_EXTENT = 0.03
    const val TRIANGLES = 12

    fun center(head: Vec3, bob: Double) = head + Vec3(0.0, bob, 0.0)

    fun meshData() = mesh {
        val size = HALF_EXTENT
        val clear = Rgba(0f, 0f, 0f, 0f)
        for (z in listOf(-size, size)) {
            vertex(Vec3(-size, -size, z), clear)
            vertex(Vec3(size, -size, z), clear)
            vertex(Vec3(size, size, z), clear)
            vertex(Vec3(-size, size, z), clear)
        }
        quad(0, 3, 2, 1)
        quad(4, 5, 6, 7)
        quad(0, 4, 7, 3)
        quad(1, 2, 6, 5)
        quad(0, 1, 5, 4)
        quad(3, 7, 6, 2)
    }
}

internal class PinGesture {
    var hovered = false
        private set
    private var press: Press? = null

    fun hover(entered: Boolean) {
        hovered = entered
    }

    fun down(timeMillis: Long, hit: Vec3?) {
        press = hit?.let { Press(timeMillis, it) }
    }

    fun move(hit: Vec3?) {
        val start = press ?: return
        if (hit == null || (hit - start.hit).length() > MAX_MOVEMENT_METERS) press = null
    }

    fun up(timeMillis: Long, hit: Vec3?): Boolean {
        move(hit)
        val start = press
        press = null
        return start != null && timeMillis - start.timeMillis in 0L..MAX_PRESS_MILLIS
    }

    fun cancel() {
        press = null
        hover(false)
    }

    private data class Press(val timeMillis: Long, val hit: Vec3)

    companion object {
        const val MAX_PRESS_MILLIS = 600L
        const val MAX_MOVEMENT_METERS = 0.020
        const val HOVER_SCALE = 1.4f
    }
}
