package io.github.yamichi77.aura3dmaps

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppSettings
import io.github.yamichi77.aura3dmaps.ui.hud.SafetyMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowLog

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun phoneFallbackUsesTokyoDemoAndRemembersTheDismissedNotice() {
        val app = ApplicationProvider.getApplicationContext<Aura3dMapsApplication>()
        val settings = app.container.settings
        settings.lastMode = AppMode.HOLO
        settings.noticeShown = false
        val intent = Intent(app, MainActivity::class.java)
            .putExtra("mode", "meshprobe")
            .putExtra("demo", "tokyo")
            .putExtra("startMode", "ar")
        Robolectric.buildActivity(MainActivity::class.java, intent).setup().use {
            compose.onNodeWithText(SafetyMessage).assertIsDisplayed()
            compose.onNodeWithTag("safety_notice").performClick()
            compose.onNodeWithText(SafetyMessage).assertDoesNotExist()
            compose.onNodeWithText("AR MODE").assertIsDisplayed()
            compose.onNodeWithText("位置 ±5m").assertIsDisplayed()
            assertTrue(settings.noticeShown)
            assertEquals(AppMode.HOLO, settings.lastMode)
            assertTrue(ShadowLog.getLogsForTag("Aura3d").any {
                it.msg == "mode=meshprobe demo=tokyo startMode=ar"
            })
        }
    }

    @Test
    fun firstLaunchNoticeTimesOutAndSettingsAreRetained() {
        val app = ApplicationProvider.getApplicationContext<Aura3dMapsApplication>()
        val settings = app.container.settings
        settings.noticeShown = false
        settings.lastMode = AppMode.AR
        settings.floorOffsetMeters = 20
        settings.vpsConsent = true
        val intent = Intent(app, MainActivity::class.java).putExtra("demo", "tokyo")
        Robolectric.buildActivity(MainActivity::class.java, intent).setup().use {
            compose.onNodeWithText(SafetyMessage).assertIsDisplayed()
            compose.mainClock.advanceTimeBy(14_000)
            compose.onNodeWithText(SafetyMessage).assertIsDisplayed()
            compose.mainClock.advanceTimeBy(1_100)
            compose.onNodeWithText(SafetyMessage).assertDoesNotExist()
            compose.onNodeWithText("AR MODE").assertIsDisplayed()
            val reopened = AppSettings(app)
            assertTrue(reopened.noticeShown)
            assertEquals(20, reopened.floorOffsetMeters)
            assertTrue(reopened.vpsConsent)
        }
    }
}
