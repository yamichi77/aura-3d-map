package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.data.model.HeightSource
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
import io.github.yamichi77.aura3dmaps.diorama.ui.holoCoordinates
import io.github.yamichi77.aura3dmaps.geo.GeoMath
import io.github.yamichi77.aura3dmaps.geo.LatLng
import io.github.yamichi77.aura3dmaps.ui.theme.HoloPalette
import java.util.Locale
import kotlin.math.roundToInt

internal data class InfoCardActions(
    val realSpaceOn: Boolean = false,
    val canToggleRealSpace: Boolean = true,
    val center: () -> Unit = {},
    val showInHolo: () -> Unit = {},
    val toggleRealSpace: () -> Unit = {},
    val delete: () -> Unit = {},
    val close: () -> Unit = {},
)

@Composable
internal fun InfoCard(
    details: PinDetails?,
    loading: Boolean,
    actions: InfoCardActions,
    mode: AppMode,
    currentPosition: LatLng? = null,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.matchParentSize()) {
            val inset = 2.dp.toPx()
            val length = 12.dp.toPx()
            val color = HoloPalette.cyan.copy(alpha = 0.7f)
            for ((x, dx) in listOf(inset to 1, (size.width - inset) to -1)) {
                for ((y, dy) in listOf(inset to 1, (size.height - inset) to -1)) {
                    drawLine(color, Offset(x, y), Offset(x + dx * length, y), 1f)
                    drawLine(color, Offset(x, y), Offset(x, y + dy * length), 1f)
                }
            }
            drawLine(color, Offset(19.dp.toPx(), inset), Offset(size.width - 19.dp.toPx(), inset), 1f)
        }
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 7.dp)) {
            Text("TARGET INFO", color = HoloPalette.cyan, fontSize = 12.sp, lineHeight = 14.sp)
            val poi = details?.poi
            val user = poi?.source == PoiSource.USER
            Column(Modifier.weight(1f).fillMaxWidth().testTag("info_rows").verticalScroll(rememberScrollState())) {
                if (poi != null) {
                    Text(poi.name, color = HoloPalette.core, fontSize = 22.sp, lineHeight = 26.sp)
                    InfoLine(poi.category.label())
                    InfoLine(currentPosition?.let { directionAndDistance(it, poi.position) } ?: "方位・距離 不明")
                    val height = poi.heightMeters?.roundToInt()
                    val levels = poi.tags["building:levels"]?.toDoubleOrNull()?.takeIf(Double::isFinite)?.roundToInt()
                    val heightText = if (height == null) "高さ 不明" else when (poi.heightSource) {
                        HeightSource.WIKIDATA -> "高さ $height m（Wikidata）"
                        HeightSource.OSM_TAG -> "高さ $height m（OSM）"
                        HeightSource.VECTOR_TILE -> "高さ $height m（OpenMapTiles）"
                        HeightSource.LEVELS -> "約 $height m" + (levels?.let { "（$it 階）" } ?: "")
                        HeightSource.DEFAULT -> "約 $height m（既定値）"
                        null -> "高さ $height m"
                    }
                    InfoLine(heightText)
                    InfoLine((details.groundElevationMeters ?: poi.groundElevationMeters)?.let { "標高 ${it.roundToInt()} m" }
                        ?: "標高 不明")
                    if (!loading) {
                        InfoLine(details.address ?: "住所 不明")
                        details.description?.let { InfoLine(it) }
                        details.openingHours?.let { InfoLine("営業時間 $it") }
                        details.website?.let { InfoLine(it) }
                    }
                }
                if (loading) InfoLine("取得中…")
                if (poi != null) {
                    InfoLine(poi.position.holoCoordinates())
                    listOfNotNull(
                        when {
                            poi.id.startsWith("mvt:") -> "© OpenMapTiles © OpenStreetMap contributors"
                            poi.source == PoiSource.OSM || poi.source == PoiSource.DEMO -> "© OpenStreetMap contributors"
                            else -> null
                        },
                        details.descriptionSource,
                        "標高: 国土地理院".takeIf { details.groundElevationMeters != null },
                    ).distinct().forEach { InfoLine(it) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (poi != null) {
                    if (mode == AppMode.HOLO) CardAction("ここを中心に", actions.center)
                    else CardAction("ホロで見る", actions.showInHolo)
                    if (mode == AppMode.HOLO || poi.source == PoiSource.USER || poi.source == PoiSource.IMPORT) {
                        if (actions.canToggleRealSpace) {
                            CardAction("実空間ピン ${if (actions.realSpaceOn) "OFF" else "ON"}", actions.toggleRealSpace)
                        } else {
                            Text("実空間ピン 上限3", color = HoloPalette.amber, fontSize = 12.sp,
                                modifier = Modifier.padding(vertical = 5.dp))
                        }
                    }
                    if (user) CardAction("削除", actions.delete)
                }
                CardAction("閉じる", actions.close)
            }
        }
    }
}

@Composable
private fun CardAction(label: String, action: () -> Unit) {
    Text(label, modifier = Modifier.hudClick(label, action).padding(vertical = 5.dp),
        fontSize = 12.sp, lineHeight = 14.sp, color = HoloPalette.cyan)
}

@Composable
private fun InfoLine(text: String) {
    Text(text, color = HoloPalette.core, fontSize = 14.sp, lineHeight = 16.sp)
}

private fun PoiCategory.label() = when (this) {
    PoiCategory.LANDMARK -> "ランドマーク"
    PoiCategory.TOWER -> "塔"
    PoiCategory.STATION -> "駅"
    PoiCategory.TEMPLE_SHRINE -> "寺社"
    PoiCategory.MUSEUM -> "博物館・美術館"
    PoiCategory.BUILDING -> "建物"
    PoiCategory.PARK -> "公園"
    PoiCategory.USER -> "自分のピン"
    PoiCategory.IMPORTED -> "取り込み"
    PoiCategory.OTHER -> "その他"
}

private fun directionAndDistance(from: LatLng, to: LatLng): String {
    val directions = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
    val direction = directions[(GeoMath.bearingDegrees(from, to) / 45).roundToInt() % directions.size]
    val distance = GeoMath.distanceMeters(from, to)
    val text = if (distance < 1000) "${distance.roundToInt()} m" else String.format(Locale.ROOT, "%.1f km", distance / 1000)
    return "$direction $text"
}
