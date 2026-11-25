package io.github.yamichi77.aura3dmaps.preview

import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.ar.ArDemo
import io.github.yamichi77.aura3dmaps.ar.ArPipeline
import io.github.yamichi77.aura3dmaps.ar.ArProjectionInput
import io.github.yamichi77.aura3dmaps.ar.ArSafety
import io.github.yamichi77.aura3dmaps.ar.ElevationModel
import io.github.yamichi77.aura3dmaps.ar.GroundElevation
import io.github.yamichi77.aura3dmaps.data.demo.DemoDataset
import io.github.yamichi77.aura3dmaps.diorama.geometry.Vec3
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.heading.NorthSource
import io.github.yamichi77.aura3dmaps.location.MotionState
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

class ArPreviewTest {
    @Test
    fun writesNorthAndSouthTokyoPreviews() = runTest {
        val directory = File(if (File("src/test").isDirectory) ".." else ".", "build/previews")
        val north = NorthEstimate(0.0, 0.0)
        val input = ArProjectionInput(DemoDataset.TOKYO_CENTER, Vec3.ZERO, north, NorthSource.DEMO,
            ArDemo.previewPins, AppMode.AR, null, 0, null, null)
        val frame = ArPipeline(ElevationModel(GroundElevation { 5.0 })).project(input)
        for ((name, bearing) in listOf("north" to 0.0, "south" to 180.0)) {
            val visuals = ArSafety.filter(frame.pins, MotionState.STOPPED, true, north, Vec3.ZERO, -bearing)
            val file = File(directory, "ar-demo-tokyo-$name.png")
            val visibleHeads = PreviewRenderer.writeArPng(file, visuals, bearing)
            assertTrue("$name visibleHeads=$visibleHeads", visibleHeads >= 2)
        }
    }
}
