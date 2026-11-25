package io.github.yamichi77.aura3dmaps.diorama.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloViewState
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCard
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCardActions
import io.github.yamichi77.aura3dmaps.ui.theme.AdditiveDisplayTheme
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w640dp-h400dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HoloPanelsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val center = LatLng(35.6812, 139.7671)
    private val poi = Poi("building:1", "サンプルタワー", center, PoiCategory.TOWER, 38.0, HeightSource.LEVELS,
        null, 0.9, tags = mapOf("building:levels" to "12"), source = PoiSource.OSM)
    private val details = PinDetails(poi, "東京都千代田区丸の内", "展示室のある塔", "Wikipedia（CC BY-SA）",
        12.0, "09:00–17:00", "https://example.org/")

    @Test
    fun consoleCallsAllSevenActionsAndShowsReadoutsAndMotion() {
        val actions = mutableListOf<ConsoleAction>()
        val status = mutableStateOf(DataStatus.LINK)
        val walking = mutableStateOf(false)
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(560.dp, 80.dp).background(Color.Black).testTag("console")) {
                    ConsolePanel(HoloViewState(center), status.value, walking.value, actions::add)
                }
            }
        }
        for (action in ConsoleAction.entries) compose.onNodeWithTag(action.label).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(ConsoleAction.entries.toList(), actions) }
        for (label in listOf("R 300m ・ 1:750", "35.6812N 139.7671E",
            "© OpenMapTiles © OpenStreetMap contributors", "DATA LINK…")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.runOnIdle {
            status.value = DataStatus.OFFLINE
            walking.value = true
        }
        compose.onNodeWithText("歩行中: 立ち止まって操作", substring = true).assertIsDisplayed()
        compose.onNodeWithText("OFFLINE", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("console").savePreview("holo-console")
    }

    @Test
    fun cardShowsDetailsLoadingAndTheOsmLimit() {
        val loading = mutableStateOf(true)
        val shown = mutableStateOf(details)
        var toggleCount = 0
        val canToggle = mutableStateOf(false)
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(340.dp, 280.dp).background(Color.Black).testTag("card")) {
                    InfoCard(shown.value, loading.value, InfoCardActions(canToggleRealSpace = canToggle.value,
                        toggleRealSpace = { toggleCount++ }), AppMode.HOLO, LatLng(35.6800, 139.7660))
                }
            }
        }
        compose.onNodeWithText("取得中…").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("実空間ピン 上限3").assertIsDisplayed()
        compose.onNodeWithTag("実空間ピン ON").assertDoesNotExist()
        compose.onNodeWithTag("削除").assertDoesNotExist()
        compose.runOnIdle {
            loading.value = false
            canToggle.value = true
        }
        compose.onNodeWithTag("実空間ピン ON").performClick()
        compose.runOnIdle { assertEquals(1, toggleCount) }
        for (label in listOf("展示室のある塔", "東京都千代田区丸の内", "約 38 m（12 階）", "標高 12 m", "塔",
            "営業時間 09:00–17:00", "https://example.org/", "35.6812N 139.7671E", "© OpenStreetMap contributors",
            "Wikipedia（CC BY-SA）", "標高: 国土地理院")) {
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("北東 ", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("サンプルタワー").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("TARGET INFO").assertIsDisplayed()
        compose.runOnIdle { shown.value = details.copy(poi = poi.copy(id = "mvt:building:1")) }
        compose.onNodeWithText("© OpenMapTiles © OpenStreetMap contributors").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            shown.value = details.copy(poi = poi.copy(heightMeters = 21.0, heightSource = HeightSource.OSM_TAG))
        }
        compose.onNodeWithText("高さ 21 m（OSM）").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            shown.value = details.copy(poi = poi.copy(heightMeters = 332.6, heightSource = HeightSource.WIKIDATA))
        }
        compose.onNodeWithText("高さ 333 m（Wikidata）").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("サンプルタワー").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("card").savePreview("holo-card")
    }

    @Test
    fun sharedCardShowsDeleteOnlyForUserPinsAndLinksBackToHoloInAr() {
        val selected = mutableStateOf(details.copy(poi = poi.copy(source = PoiSource.USER)))
        var deleted = false
        var closed = false
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(340.dp, 280.dp)) {
                    InfoCard(selected.value, false, InfoCardActions(realSpaceOn = true,
                        delete = { deleted = true }, close = { closed = true }), AppMode.AR)
                }
            }
        }
        compose.onNodeWithTag("削除").assertIsDisplayed().performClick()
        compose.onNodeWithTag("ホロで見る").assertIsDisplayed()
        compose.onNodeWithTag("実空間ピン OFF").assertIsDisplayed()
        compose.onNodeWithTag("閉じる").performClick()
        compose.runOnIdle {
            assertEquals(true, deleted && closed)
            selected.value = details.copy(poi = poi.copy(source = PoiSource.IMPORT))
        }
        compose.onNodeWithTag("削除").assertDoesNotExist()
        compose.onNodeWithTag("実空間ピン OFF").assertIsDisplayed()
    }

    private fun SemanticsNodeInteraction.savePreview(name: String) {
        val directory = File(if (File("src/test").isDirectory) ".." else ".", "build/previews")
        check(directory.isDirectory || directory.mkdirs())
        val bounds = fetchSemanticsNode().boundsInWindow
        val bitmap = compose.runOnIdle {
            Bitmap.createBitmap(bounds.width.roundToInt(), bounds.height.roundToInt(), Bitmap.Config.ARGB_8888).apply {
                val canvas = Canvas(this)
                canvas.translate(-bounds.left, -bounds.top)
                compose.activity.window.decorView.draw(canvas)
            }
        }
        File(directory, "$name.png").outputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
