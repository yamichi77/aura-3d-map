package io.github.yamichi77.aura3dmaps.diorama.ui

import androidx.activity.ComponentActivity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.app.AppState
import io.github.yamichi77.aura3dmaps.app.DataStatus
import io.github.yamichi77.aura3dmaps.app.NorthStatus
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.Poi
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.data.pins.PinDisplayGroup
import io.github.yamichi77.aura3dmaps.data.wikidata.CommonsPhoto
import io.github.yamichi77.aura3dmaps.data.wikidata.CommonsPhotoClient
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataDate
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataDetails
import io.github.yamichi77.aura3dmaps.diorama.scene.HoloViewState
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.location.LocationSample
import io.github.yamichi77.aura3dmaps.location.MotionState
import io.github.yamichi77.aura3dmaps.preview.PreviewRenderer
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCard
import io.github.yamichi77.aura3dmaps.ui.hud.InfoCardActions
import io.github.yamichi77.aura3dmaps.ui.theme.AdditiveDisplayTheme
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
        12.0, "09:00–17:00", "https://example.org/", elevationFromGsi = true)

    @Test
    fun consoleCallsAllActionsIncludingArAndShowsReadoutsAndMotion() {
        val actions = mutableListOf<ConsoleAction>()
        val state = mutableStateOf(AppState(
            location = LocationSample(0, center.lat, center.lng, 8f),
            data = DataStatus.LINK,
            north = NorthStatus.Vps(3.0),
            visiblePinGroups = PinDisplayGroup.all,
        ))
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(620.dp, 127.dp).background(Color.Black).testTag("console")) {
                    ConsolePanel(HoloViewState(center), state.value, actions::add, onToggleGroup = { group ->
                        state.value = state.value.copy(visiblePinGroups = state.value.visiblePinGroups - group)
                    })
                }
            }
        }
        for (action in ConsoleAction.entries) {
            val tag = if (action == ConsoleAction.OPEN_AR) "ar" else action.label
            compose.onNodeWithTag(tag).assertIsDisplayed().performClick()
        }
        compose.runOnIdle { assertEquals(ConsoleAction.entries.toList(), actions) }
        for (group in PinDisplayGroup.entries) compose.onNodeWithTag("pin_group_${group.name}").assertIsDisplayed().assertIsOn()
        compose.onNodeWithTag("pin_group_SHOP").performClick().assertIsOff()
        for (label in listOf("R 300m ・ 1:750", "35.6812N 139.7671E",
            "© OpenMapTiles © OpenStreetMap contributors", "位置 ±8m", "方位 VPS ±3°", "DATA LINK…")) {
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.runOnIdle {
            state.value = state.value.copy(data = DataStatus.OFFLINE, motion = MotionState.WALKING)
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
                Box(Modifier.size(340.dp, 360.dp).background(Color.Black).testTag("card")) {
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
        for (label in listOf("展示室のある塔", "東京都千代田区丸の内", "約 38 m", "地上階数 12 階", "標高 12 m", "塔",
            "営業時間 09:00–17:00", "https://example.org/", "© OpenStreetMap contributors",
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
    fun richCardShowsPhotoSixFactsAndAttributions() {
        val poster = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEEEEEE.toInt() }
        Canvas(poster).apply {
            drawColor(0xFF252525.toInt())
            drawPath(Path().apply {
                moveTo(80f, 12f)
                lineTo(92f, 98f)
                lineTo(120f, 148f)
                lineTo(40f, 148f)
                lineTo(68f, 98f)
                close()
            }, paint)
            paint.color = 0xFF555555.toInt()
            for (y in 90..140 step 12) drawRect(64f, y.toFloat(), 96f, y + 4f, paint)
        }
        val rich = details.copy(
            poi = poi.copy(name = "東京タワー", heightMeters = 332.6, heightSource = HeightSource.WIKIDATA),
            wikidata = WikidataDetails(
                types = listOf("電波塔"), inception = WikidataDate(1958, null, null),
                opening = WikidataDate(1958, 12, 23), levels = 6.toBigDecimal(),
                architects = listOf("設計者名"), operators = listOf("運営者名"), designations = listOf("登録有形文化財"),
                website = "https://example.invalid/",
            ),
            photo = CommonsPhoto(CommonsPhotoClient.photoLuminanceMask(poster), "作者名", "CC BY-SA 4.0",
                "https://commons.wikimedia.org/wiki/File:Sample.jpg"),
            wikipediaArticleUrl = "https://ja.wikipedia.org/wiki/Example",
        )
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(340.dp, 360.dp).background(Color.Black).testTag("card")) {
                    InfoCard(rich, false, InfoCardActions(), AppMode.HOLO, LatLng(35.6800, 139.7660))
                }
            }
        }
        compose.onNodeWithContentDescription("施設写真").assertIsDisplayed()
        compose.onNodeWithText("電波塔").assertIsDisplayed()
        compose.onNodeWithText("写真: 作者名 / CC BY-SA 4.0 (Wikimedia Commons)", substring = true).assertIsDisplayed()
        val rows = listOf("高さ 333 m（Wikidata）", "創設・開業 1958年", "地上階数 6 階", "設計者 設計者名",
            "運営者 運営者名", "指定 登録有形文化財")
        assertEquals(rows, rich.facts().map { it.text })
        for (row in rows + listOf("展示室のある塔", "Wikidata", "Wikipedia（CC BY-SA）", "© OpenStreetMap contributors")) {
            compose.onNodeWithText(row).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("営業時間 09:00–17:00").assertDoesNotExist()
        compose.onNodeWithText("標高: 国土地理院").assertDoesNotExist()
        compose.onNodeWithTag("card").savePreview("info-card-rich-sources")
        compose.onNodeWithContentDescription("施設写真").performScrollTo()
        compose.onNodeWithTag("card").savePreview("info-card-rich")
    }

    @Test
    fun sparseCardHasNoPhotoOrUnusedSources() {
        val sparse = PinDetails(poi.copy(name = "小さな公園", heightMeters = null, heightSource = null,
            category = PoiCategory.PARK, tags = emptyMap()), null, null, null, null, null, null)
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(390.dp, 381.dp).background(Color.Black).testTag("card")) {
                    InfoCard(sparse, false, InfoCardActions(), AppMode.AR, LatLng(35.6800, 139.7660))
                }
            }
        }
        compose.onNodeWithText("小さな公園").assertIsDisplayed()
        compose.onNodeWithText("© OpenStreetMap contributors").assertIsDisplayed()
        compose.onNodeWithContentDescription("施設写真").assertDoesNotExist()
        compose.onNodeWithText("Wikimedia Commons", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Wikidata").assertDoesNotExist()
        compose.onNodeWithText("Wikipedia", substring = true).assertDoesNotExist()
        compose.onNodeWithText("高さ 不明").assertDoesNotExist()
        compose.onNodeWithTag("card").savePreview("info-card-sparse")
    }

    @Test
    fun cardShowsNearbyCategoryNamesAndKeepsWikidataTypes() {
        fun osmPin(id: String, tags: Map<String, String>) = Poi(
            "osm:$id", "施設 $id", center, PoiCategory.OTHER, null, null, null, 0.3,
            tags = tags, source = PoiSource.OSM,
        )
        fun card(poi: Poi) = PinDetails(poi, null, null, null, null, null, null)

        val cafe = osmPin("1", mapOf("amenity" to "cafe"))
        val cases = listOf(
            "飲食" to card(cafe).copy(wikidata = WikidataDetails(types = listOf("喫茶店"))),
            "買物" to card(osmPin("2", mapOf("shop" to "convenience"))),
            "宿泊" to card(osmPin("3", mapOf("tourism" to "hotel"))),
            "公共施設" to card(osmPin("4", mapOf("amenity" to "hospital"))),
            "Wikipedia の名所" to card(Poi(
                "wiki:1", "名所", center, PoiCategory.LANDMARK, null, null, null, 0.5, source = PoiSource.WIKI,
            )),
        )
        val selected = mutableStateOf(cases.first().second)
        compose.setContent {
            AdditiveDisplayTheme {
                Box(Modifier.size(340.dp, 360.dp)) {
                    InfoCard(selected.value, false, InfoCardActions(), AppMode.HOLO)
                }
            }
        }
        compose.onNodeWithText("喫茶店").assertIsDisplayed()
        for ((label, card) in cases) {
            compose.runOnIdle { selected.value = card }
            compose.onNodeWithText(label).assertIsDisplayed()
            compose.onNodeWithText("◆").assertIsDisplayed()
        }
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
        val bounds = fetchSemanticsNode().boundsInWindow
        compose.runOnIdle { PreviewRenderer.savePanel(compose.activity.window.decorView, bounds, name) }
    }
}
