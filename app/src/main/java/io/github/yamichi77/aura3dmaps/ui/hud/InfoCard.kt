package io.github.yamichi77.aura3dmaps.ui.hud

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yamichi77.aura3dmaps.app.AppMode
import io.github.yamichi77.aura3dmaps.ar.pinColor
import io.github.yamichi77.aura3dmaps.ar.scene.composeColor
import io.github.yamichi77.aura3dmaps.data.model.NearbyPoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PinDetails
import io.github.yamichi77.aura3dmaps.data.model.PinFactSource
import io.github.yamichi77.aura3dmaps.data.model.PoiCategory
import io.github.yamichi77.aura3dmaps.data.model.PoiSource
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
            key(poi?.id) {
                Column(Modifier.weight(1f).fillMaxWidth().testTag("info_rows").verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (details != null) CardContent(details, loading, currentPosition)
                    if (loading) InfoLine("取得中…")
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
                            Text("実空間ピン 上限3", color = HoloPalette.amber, fontSize = 14.sp,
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
private fun CardContent(details: PinDetails, loading: Boolean, currentPosition: LatLng?) {
    val poi = details.poi
    val types = details.wikidata?.types.orEmpty()
    val cuisine = details.osmCuisine.takeIf { types.isEmpty() }
    val nearbyLabel = poi.nearbyCategory?.label()
    val wikidataLabel = types.joinToString("・").ifEmpty { null }
    val category = nearbyLabel ?: wikidataLabel ?: listOfNotNull(poi.category.label(), cuisine).joinToString("・")
    val photo = details.photo
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (photo != null) {
            Image(
                photo.luminanceMask.asImageBitmap(), contentDescription = "施設写真",
                modifier = Modifier.size(96.dp, 84.dp),
                colorFilter = ColorFilter.tint(HoloPalette.cyan),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(poi.name, color = HoloPalette.core, fontSize = 22.sp, lineHeight = 26.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("◆", color = pinColor(poi).composeColor(), fontSize = 12.sp, lineHeight = 16.sp)
                InfoLine(category)
            }
            if (nearbyLabel != null) {
                (wikidataLabel ?: cuisine)?.takeUnless { it == nearbyLabel }?.let { InfoLine(it) }
            }
            InfoLine(currentPosition?.let { directionAndDistance(it, poi.position) } ?: "方位・距離 不明")
        }
    }
    if (photo != null) {
        InfoLine("写真: ${photo.artist} / ${photo.license} (Wikimedia Commons)・シアン加工", photo.filePageUrl)
    }
    val facts = details.facts(loading)
    if (facts.isNotEmpty()) {
        Column { facts.forEach { InfoLine(it.text) } }
    }
    if (!loading) details.description?.let { InfoLine(it) }

    val sources = facts.mapNotNull { it.source }.toSet()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (types.isNotEmpty() || photo != null || PinFactSource.WIKIDATA in sources ||
            (!loading && details.descriptionSource == "Wikidata")) {
            InfoLine("Wikidata")
        }
        if (!loading && details.descriptionSource == "Wikipedia（CC BY-SA）") {
            val label = "Wikipedia（CC BY-SA）" + if (details.descriptionShortened) "（抜粋）" else ""
            InfoLine(label, details.wikipediaArticleUrl)
        }
        if (poi.id.startsWith("mvt:") || PinFactSource.OPEN_MAP_TILES in sources) {
            InfoLine("© OpenMapTiles © OpenStreetMap contributors")
        } else if ((!poi.id.startsWith("wiki:") && (poi.source == PoiSource.OSM || poi.source == PoiSource.DEMO)) ||
            cuisine != null || PinFactSource.OSM in sources) {
            InfoLine("© OpenStreetMap contributors")
        }
        if (PinFactSource.GSI in sources) InfoLine("標高: 国土地理院")
    }
}

@Composable
private fun CardAction(label: String, action: () -> Unit) {
    Text(label, modifier = Modifier.hudClick(label, action).padding(vertical = 5.dp),
        fontSize = 14.sp, lineHeight = 16.sp, color = HoloPalette.cyan)
}

@Composable
private fun InfoLine(text: String, url: String? = null) {
    val content = buildAnnotatedString {
        if (url == null) append(text)
        else withLink(LinkAnnotation.Url(url, TextLinkStyles(
            style = SpanStyle(color = HoloPalette.cyan, textDecoration = TextDecoration.Underline),
        ))) { append(text) }
    }
    Text(content, color = HoloPalette.core, fontSize = 14.sp, lineHeight = 16.sp)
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

private fun NearbyPoiCategory.label() = when (this) {
    NearbyPoiCategory.FOOD -> "飲食"
    NearbyPoiCategory.SHOP -> "買物"
    NearbyPoiCategory.LODGING -> "宿泊"
    NearbyPoiCategory.PUBLIC -> "公共施設"
    NearbyPoiCategory.WIKI -> "Wikipedia の名所"
}

private fun directionAndDistance(from: LatLng, to: LatLng): String {
    val directions = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
    val direction = directions[(GeoMath.bearingDegrees(from, to) / 45).roundToInt() % directions.size]
    val distance = GeoMath.distanceMeters(from, to)
    val text = if (distance < 1000) "${distance.roundToInt()} m" else String.format(Locale.ROOT, "%.1f km", distance / 1000)
    return "$direction $text"
}
