package io.github.yamichi77.aura3dmaps.ar.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.app.NorthStatus
import io.github.yamichi77.aura3dmaps.ar.ArPinColor
import io.github.yamichi77.aura3dmaps.ar.ArPinStyle
import io.github.yamichi77.aura3dmaps.ar.ArPinVisual
import io.github.yamichi77.aura3dmaps.ar.CalibrationCandidate
import io.github.yamichi77.aura3dmaps.ar.CalibrationFlow
import io.github.yamichi77.aura3dmaps.ar.CalibrationState
import io.github.yamichi77.aura3dmaps.ar.placement
import io.github.yamichi77.aura3dmaps.ar.scene.PinBillboardPanel
import io.github.yamichi77.aura3dmaps.ar.testPoi
import io.github.yamichi77.aura3dmaps.heading.NorthEstimate
import io.github.yamichi77.aura3dmaps.location.LocationSample
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.preview.PreviewRenderer
import io.github.yamichi77.aura3dmaps.ui.theme.AdditiveDisplayTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArPanelsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun billboardShowsDistanceHeightUncertaintyAndLockAndHidesWalkingLabel() {
        val pin = placement("tower", 218.0, distance = 1_200.0, uncertainty = 15.0)
        val value = mutableStateOf(ArPinVisual(pin.copy(poi = pin.poi.copy(name = "東京タワー", heightMeters = 333.0)),
            1f, true, true, false, ArPinStyle(ArPinColor.CYAN, dashed = true)))
        var presses = 0
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(250.dp, 156.dp)) { PinBillboardPanel(value.value, true, { presses++ }) }
            }
        }
        compose.onNodeWithText("東京タワー", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("1.2 km ・ ▲333 m ・ ±15°", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("つまむ: 情報", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("ar_pin").performClick()
        compose.runOnIdle {
            assertEquals(1, presses)
            value.value = value.value.copy(showLabel = false, opacity = 0.3f)
        }
        compose.onNodeWithText("東京タワー", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("つまむ: 情報", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun calibrationPanelFollowsTheFlowAndShowsNoDirectionWithoutNorth() {
        val candidate = CalibrationCandidate(testPoi("東京駅"), 0.0, 250.0)
        val flow = CalibrationFlow().apply { open() }
        val state = mutableStateOf(flow.state)
        fun update(action: () -> Unit) { action(); state.value = flow.state }
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(328.dp, 220.dp)) {
                    CalibrationPanel(state.value, listOf(candidate), false,
                        { update { flow.aim(it) } },
                        { update { flow.rotate(NorthEstimate(0.0, 3.0)) } },
                        { update { flow.complete(0) } },
                        { update(flow::cancel) })
                }
            }
        }
        compose.onNodeWithText("方向の目安なし").assertIsDisplayed()
        compose.onNodeWithText("250 m").assertIsDisplayed()
        compose.onNodeWithTag("東京駅").performClick()
        compose.onNodeWithText("東京駅 を手で指して、つまんでください").assertIsDisplayed()
        compose.onNodeWithTag("やめる").performClick()
        compose.runOnIdle { update(flow::open) }
        compose.onNodeWithTag("回して合わせる").performClick()
        compose.onNodeWithText("左右につまんで動かすとピンが回ります").assertIsDisplayed()
        compose.onNodeWithTag("決定").performClick()
        compose.onNodeWithText("方位を合わせました").assertIsDisplayed()
        compose.runOnIdle { assertEquals(CalibrationState.Complete(0), state.value) }
    }

    @Test
    fun consentDisclosesCameraTransferAndDeliversBothChoices() {
        val answers = mutableListOf<Boolean>()
        compose.setContent {
            AdditiveDisplayTheme { GeospatialConsentPanel { answers += it } }
        }
        compose.onNodeWithText(VPS_NOTICE).assertIsDisplayed()
        compose.onNodeWithTag("使わない").performClick()
        compose.onNodeWithTag("使う").performClick()
        compose.runOnIdle { assertEquals(listOf(false, true), answers) }
    }

    @Test
    fun consoleShowsLiveStatusAndHandlesCalibrationFloorCycleAndHolo() {
        val settings = AppSettings(ApplicationProvider.getApplicationContext())
        val controller = ModeController(settings, startMode = AppMode.AR)
        controller.updateLocation(LocationSample(0, 35.6812, 139.7671, 8f), MotionState.STOPPED)
        controller.updateDataStatus(DataStatus.OK)
        controller.updateElevationStatus("DEM")
        var calibration = 0
        val state = mutableStateOf(controller.state.value)
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(390.dp, 142.dp).background(Color.Black).testTag("ar_console")) {
                    ArConsolePanel(state.value,
                        onHolo = { controller.setMode(AppMode.HOLO) },
                        onCalibration = { calibration++ },
                        onCycleFloor = {
                            controller.cycleFloorOffset()
                            state.value = controller.state.value
                        })
                }
            }
        }
        for (label in listOf("位置 ±8m", "方位 未設定", "高度 DEM", "DATA OK")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onNodeWithTag("方位合わせ").assertIsDisplayed().performClick()
        compose.runOnIdle {
            controller.updateNorth(NorthStatus.Walking(9.0))
            state.value = controller.state.value
        }
        compose.onNodeWithText("方位 歩行 ±9°").assertIsDisplayed()
        for (offset in listOf(0, 5, 10, 20, 50)) {
            compose.onNodeWithTag("床 +${offset}m").assertIsDisplayed().performClick()
        }
        compose.onNodeWithTag("床 +0m").assertIsDisplayed()
        val bounds = compose.onNodeWithTag("ar_console").fetchSemanticsNode().boundsInWindow
        compose.runOnIdle { PreviewRenderer.savePanel(compose.activity.window.decorView, bounds, "ar-console") }
        compose.onNodeWithTag("holo").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, calibration)
            assertEquals(AppMode.HOLO, settings.lastMode)
            assertEquals(0, settings.floorOffsetMeters)
        }
    }
}
