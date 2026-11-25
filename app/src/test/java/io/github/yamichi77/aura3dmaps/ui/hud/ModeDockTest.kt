package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.app.ModeController
import io.github.yamichi77.aura3dmaps.app.NorthStatus
import io.github.yamichi77.aura3dmaps.location.LocationSample
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.ui.theme.AdditiveDisplayTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w400dp-h400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModeDockTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var controller: ModeController
    private val location = LocationSample(0, 35.6812, 139.7671, 8f)

    @Before
    fun initializeState() {
        val settings = AppSettings(ApplicationProvider.getApplicationContext())
        controller = ModeController(settings, startMode = AppMode.HOLO)
        controller.updateLocation(location, MotionState.STOPPED)
        controller.updateDataStatus(DataStatus.OK)
    }

    @Test
    fun switchesBothModesAndDisplaysLiveStatus() {
        showDock()
        compose.onNodeWithTag("holo").assertIsSelected()
        compose.onNodeWithText("位置 ±8m").assertIsDisplayed()
        compose.onNodeWithText("方位 未設定").assertIsDisplayed()
        compose.onNodeWithText("DATA OK").assertIsDisplayed()

        compose.onNodeWithTag("ar").performClick().assertIsSelected()
        compose.onNodeWithTag("holo").assertIsNotSelected()
        compose.runOnIdle {
            assertEquals(AppMode.AR, controller.state.value.mode)
            assertEquals(AppMode.AR, AppSettings(ApplicationProvider.getApplicationContext()).lastMode)
            controller.updateNorth(NorthStatus.Vps(3.0))
            controller.updateDataStatus(DataStatus.LINK)
        }
        compose.onNodeWithText("方位 VPS ±3°").assertIsDisplayed()
        compose.onNodeWithText("DATA LINK…").assertIsDisplayed()
        compose.onNodeWithTag("holo").performClick().assertIsSelected()
    }

    @Test
    fun arControlsShowDemoNorthElevationAndPersistFloorOnlyInAr() {
        var calibration = 0
        compose.setContent {
            val state by controller.state.collectAsStateWithLifecycle()
            AdditiveDisplayTheme {
                ModeDock(state, false, {}, controller::setMode,
                    onCalibration = { calibration++ }, onCycleFloor = controller::cycleFloorOffset)
            }
        }
        compose.onNodeWithTag("方位合わせ").assertDoesNotExist()
        compose.onNodeWithTag("床 +0m").assertDoesNotExist()
        compose.onNodeWithTag("ar").performClick()
        compose.runOnIdle {
            controller.updateNorth(NorthStatus.Demo)
            controller.updateElevationStatus("DEM")
        }
        compose.onNodeWithText("方位 デモ").assertIsDisplayed()
        compose.onNodeWithText("高度 DEM").assertIsDisplayed()
        compose.onNodeWithTag("方位合わせ").performClick()
        compose.onNodeWithTag("床 +0m").performClick()
        compose.onNodeWithTag("床 +5m").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(1, calibration)
            assertEquals(5, AppSettings(ApplicationProvider.getApplicationContext()).floorOffsetMeters)
        }
        compose.onNodeWithTag("holo").performClick()
        compose.onNodeWithText("高度 DEM").assertDoesNotExist()
        compose.onNodeWithTag("床 +5m").assertDoesNotExist()
    }

    @Test
    fun fastMotionOnlyDisplaysItsWarningEvenIfTheModeChanges() {
        showDock(showNotice = true)
        compose.onNodeWithText(SafetyMessage).assertIsDisplayed()
        compose.runOnIdle {
            controller.updateLocation(location, MotionState.FAST)
            controller.setMode(AppMode.AR)
        }
        compose.onNodeWithText("高速移動中のため非表示").assertIsDisplayed()
        compose.onNodeWithText(SafetyMessage).assertDoesNotExist()
        compose.onNodeWithTag("holo").assertDoesNotExist()
        compose.onNodeWithTag("ar").assertDoesNotExist()
        compose.onNodeWithTag("mode_status").assertDoesNotExist()
    }

    private fun showDock(showNotice: Boolean = false) {
        compose.setContent {
            val state by controller.state.collectAsStateWithLifecycle()
            AdditiveDisplayTheme { ModeDock(state, showNotice, {}, controller::setMode) }
        }
    }
}
