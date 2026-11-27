package io.github.yamichi77.aura3dmaps.preview

import io.github.yamichi77.aura3dmaps.ar.ArSafetyResult
import io.github.yamichi77.aura3dmaps.ar.relativeBearing
import io.github.yamichi77.aura3dmaps.diorama.geometry.MeshData
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.tan

object PreviewRenderer {
    internal fun savePanel(view: android.view.View, bounds: androidx.compose.ui.geometry.Rect, name: String) {
        val directory = File(if (File("src/test").isDirectory) ".." else ".", "build/previews")
        check(directory.isDirectory || directory.mkdirs())
        val bitmap = android.graphics.Bitmap.createBitmap(
            bounds.width.roundToInt(), bounds.height.roundToInt(), android.graphics.Bitmap.Config.ARGB_8888,
        )
        val canvas = android.graphics.Canvas(bitmap)
        canvas.translate(-bounds.left, -bounds.top)
        view.draw(canvas)
        File(directory, "$name.png").outputStream().use {
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    data class Camera(
        val eye: Vec3,
        val target: Vec3 = Vec3.ZERO,
        val up: Vec3 = Vec3(0.0, 1.0, 0.0),
        val verticalFovDegrees: Double = 45.0,
    )

    class Transform(private val rowMajor: DoubleArray) {
        init { require(rowMajor.size == 16) }

        fun apply(x: Double, y: Double, z: Double): Vec3 {
            val m = rowMajor
            val w = m[12] * x + m[13] * y + m[14] * z + m[15]
            return Vec3(
                (m[0] * x + m[1] * y + m[2] * z + m[3]) / w,
                (m[4] * x + m[5] * y + m[6] * z + m[7]) / w,
                (m[8] * x + m[9] * y + m[10] * z + m[11]) / w,
            )
        }

        companion object {
            val IDENTITY = scaleY(1.0)

            fun scaleY(scale: Double) = Transform(doubleArrayOf(
                1.0, 0.0, 0.0, 0.0,
                0.0, scale, 0.0, 0.0,
                0.0, 0.0, 1.0, 0.0,
                0.0, 0.0, 0.0, 1.0,
            ))

            fun translate(offset: Vec3) = yaw(0.0, offset)

            fun yaw(degrees: Double, offset: Vec3 = Vec3.ZERO): Transform {
                val angle = Math.toRadians(degrees)
                val c = kotlin.math.cos(angle)
                val s = kotlin.math.sin(angle)
                return Transform(doubleArrayOf(
                    c, 0.0, -s, offset.x,
                    0.0, 1.0, 0.0, offset.y,
                    s, 0.0, c, offset.z,
                    0.0, 0.0, 0.0, 1.0,
                ))
            }
        }
    }

    data class Draw(val mesh: MeshData, val transform: Transform = Transform.IDENTITY)

    private const val NEAR = 0.01
    private const val SAMPLES_PER_AXIS = 2

    fun writePng(
        file: File, draws: List<Draw>, camera: Camera, width: Int = 1600, height: Int = 1000,
    ): BufferedImage {
        val raster = Raster(width, height, camera)
        for (draw in draws) raster.draw(draw)
        val image = raster.image()
        file.parentFile?.mkdirs()
        check(ImageIO.write(image, "png", file))
        return image
    }

    fun saturatedPixelFraction(image: BufferedImage): Double {
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        // Rec.709 luminance weights applied to the renderer's normalized additive RGB.
        val brightPixels = pixels.count { pixel ->
            val red = pixel ushr 16 and 255
            val green = pixel ushr 8 and 255
            val blue = pixel and 255
            2126 * red + 7152 * green + 722 * blue > 0.92 * 255 * 10_000
        }
        return brightPixels.toDouble() / pixels.size
    }


    /** Project the AR heads into the AURA field of view. Line pairs mark the label footprint. */
    internal fun writeArPng(file: File, visuals: ArSafetyResult, bearingDegrees: Double): Int {
        val width = 1100
        val height = 740
        val focal = width / (2 * tan(Math.toRadians(30.5)))
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        var heads = 0
        try {
            for (pin in visuals.visible) {
                val relative = Math.toRadians(relativeBearing(pin.placement.bearingDegrees, bearingDegrees))
                val depth = kotlin.math.cos(relative)
                if (depth <= 0.0) continue
                val x = width / 2 + focal * tan(relative)
                val y = height / 2 - focal * tan(Math.toRadians(pin.placement.elevationDegrees)) / depth
                if (x !in 0.0..width.toDouble() || y !in 0.0..height.toDouble()) continue
                val color = Color(pin.style.color.rgb)
                graphics.color = Color(color.red, color.green, color.blue, (255 * pin.opacity).toInt())
                val r = focal * tan(Math.toRadians(1.10)) / depth
                val diamond = Path2D.Double().apply {
                    moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); closePath()
                }
                heads++
                val stroke = (focal * tan(Math.toRadians(0.35))).toFloat()
                graphics.stroke = BasicStroke(stroke)
                graphics.draw(diamond)
                val count = pin.placement.clusterMembers.size
                if (count == 0) {
                    graphics.fill(Ellipse2D.Double(x - stroke / 2, y - stroke / 2, stroke.toDouble(), stroke.toDouble()))
                } else if (pin.showLabel) {
                    val text = count.toString()
                    graphics.drawString(text, (x - graphics.fontMetrics.stringWidth(text) / 2).toFloat(), (y + 4).toFloat())
                }
                val bottom = y + r + focal * tan(Math.toRadians(3.0)) / depth
                graphics.stroke = BasicStroke(stroke / 2)
                graphics.draw(Line2D.Double(x, y + r, x, bottom))
                if (pin.showLabel) {
                    val left = x + r * 1.50
                    val len = (pin.placement.poi.name.length * r * 0.19).coerceIn(r, 3.8 * r)
                    graphics.draw(Line2D.Double(left, y - r * 0.30, left + len, y - r * 0.30))
                    graphics.draw(Line2D.Double(left, y + r * 0.28, left + len * 0.72, y + r * 0.28))
                }
            }
        } finally {
            graphics.dispose()
        }
        file.parentFile?.mkdirs()
        check(ImageIO.write(image, "png", file))
        return heads
    }

    private data class CameraVertex(
        val x: Double, val y: Double, val depth: Double,
        val red: Double, val green: Double, val blue: Double, val alpha: Double,
    ) {
        fun clipTo(other: CameraVertex): CameraVertex {
            val t = (NEAR - depth) / (other.depth - depth)
            fun mix(a: Double, b: Double) = a + (b - a) * t
            return CameraVertex(mix(x, other.x), mix(y, other.y), NEAR,
                mix(red, other.red), mix(green, other.green), mix(blue, other.blue), mix(alpha, other.alpha))
        }
    }

    private data class ScreenVertex(
        val x: Double, val y: Double, val invDepth: Double,
        val red: Double, val green: Double, val blue: Double, val alpha: Double,
    )

    private class Raster(private val width: Int, private val height: Int, private val camera: Camera) {
        private val sampleWidth = width * SAMPLES_PER_AXIS
        private val sampleHeight = height * SAMPLES_PER_AXIS
        private val light = FloatArray(sampleWidth * sampleHeight * 3)
        private val forward = (camera.target - camera.eye).unit()
        private val right = forward.cross(camera.up).unit()
        private val up = right.cross(forward)
        private val focal = sampleHeight / (2 * tan(Math.toRadians(camera.verticalFovDegrees) / 2))

        fun draw(draw: Draw) {
            val mesh = draw.mesh
            val vertices = Array(mesh.vertexCount) { index ->
                val p = index * 3
                val c = index * 4
                val pos = draw.transform.apply(mesh.positions[p].toDouble(),
                    mesh.positions[p + 1].toDouble(), mesh.positions[p + 2].toDouble()) - camera.eye
                CameraVertex(pos.dot(right), pos.dot(up), pos.dot(forward), mesh.colors[c].toDouble(),
                    mesh.colors[c + 1].toDouble(), mesh.colors[c + 2].toDouble(), mesh.colors[c + 3].toDouble())
            }
            val screen = Array(mesh.vertexCount) { index -> vertices[index].takeIf { it.depth >= NEAR }?.let(::project) }
            for (index in mesh.indices.indices step 3) {
                val a = mesh.indices[index]
                val b = mesh.indices[index + 1]
                val c = mesh.indices[index + 2]
                val sa = screen[a]
                val sb = screen[b]
                val sc = screen[c]
                if (sa != null && sb != null && sc != null) triangle(sa, sb, sc)
                else if (sa != null || sb != null || sc != null) clipTriangle(vertices[a], vertices[b], vertices[c])
            }
        }

        private fun clipTriangle(a: CameraVertex, b: CameraVertex, c: CameraVertex) {
            val clipped = buildList {
                var previous = c
                for (current in listOf(a, b, c)) {
                    if ((current.depth >= NEAR) != (previous.depth >= NEAR)) add(project(previous.clipTo(current)))
                    if (current.depth >= NEAR) add(project(current))
                    previous = current
                }
            }
            for (index in 1 until clipped.lastIndex) triangle(clipped[0], clipped[index], clipped[index + 1])
        }

        private fun project(v: CameraVertex): ScreenVertex {
            val inv = 1 / v.depth
            return ScreenVertex(sampleWidth * 0.5 + v.x * focal * inv, sampleHeight * 0.5 - v.y * focal * inv,
                inv, v.red * inv, v.green * inv, v.blue * inv, v.alpha * inv)
        }

        private fun triangle(a: ScreenVertex, second: ScreenVertex, third: ScreenVertex) {
            val area = edge(a, second, third.x, third.y)
            if (kotlin.math.abs(area) < 1e-8) return
            val b = if (area > 0) second else third
            val c = if (area > 0) third else second
            val minX = floor(minOf(a.x, b.x, c.x)).toInt().coerceAtLeast(0)
            val maxX = ceil(maxOf(a.x, b.x, c.x)).toInt().coerceAtMost(sampleWidth - 1)
            val minY = floor(minOf(a.y, b.y, c.y)).toInt().coerceAtLeast(0)
            val maxY = ceil(maxOf(a.y, b.y, c.y)).toInt().coerceAtMost(sampleHeight - 1)
            val includeA = topLeft(b, c)
            val includeB = topLeft(c, a)
            val includeC = topLeft(a, b)
            for (y in minY..maxY) for (x in minX..maxX) {
                val wa = edge(b, c, x + 0.5, y + 0.5)
                val wb = edge(c, a, x + 0.5, y + 0.5)
                val wc = edge(a, b, x + 0.5, y + 0.5)
                if (!inside(wa, includeA) || !inside(wb, includeB) || !inside(wc, includeC)) continue
                // Normalize perspective-correct barycentrics and add unpremultiplied RGB times alpha.
                val w = wa * a.invDepth + wb * b.invDepth + wc * c.invDepth
                val alpha = (wa * a.alpha + wb * b.alpha + wc * c.alpha) / w
                val pixel = (y * sampleWidth + x) * 3
                val factor = alpha / w
                light[pixel] += ((wa * a.red + wb * b.red + wc * c.red) * factor).toFloat()
                light[pixel + 1] += ((wa * a.green + wb * b.green + wc * c.green) * factor).toFloat()
                light[pixel + 2] += ((wa * a.blue + wb * b.blue + wc * c.blue) * factor).toFloat()
            }
        }

        fun image(): BufferedImage {
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val pixels = (image.raster.dataBuffer as DataBufferInt).data
            for (y in 0 until height) for (x in 0 until width) {
                val sample = (y * sampleWidth + x) * SAMPLES_PER_AXIS * 3
                val red = channel(sample)
                val green = channel(sample + 1)
                val blue = channel(sample + 2)
                pixels[y * width + x] = (red shl 16) or (green shl 8) or blue
            }
            return image
        }

        private fun channel(sample: Int): Int {
            val nextRow = sample + sampleWidth * 3
            val average = (light[sample] + light[sample + 3] + light[nextRow] + light[nextRow + 3]) * 0.25f
            return (average.coerceIn(0f, 1f) * 255).roundToInt()
        }

        private fun Vec3.unit(): Vec3 = this * (1.0 / length())

        private fun edge(a: ScreenVertex, b: ScreenVertex, x: Double, y: Double) =
            (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)

        private fun topLeft(a: ScreenVertex, b: ScreenVertex) = a.y > b.y || (a.y == b.y && a.x < b.x)

        private fun inside(weight: Double, includeEdge: Boolean) = weight > 0 || (weight == 0.0 && includeEdge)
    }
}
