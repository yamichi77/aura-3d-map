package io.github.yamichi77.aura3dmaps.data.model

import io.github.yamichi77.aura3dmaps.data.wikidata.CommonsPhoto
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataCount
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataDate
import io.github.yamichi77.aura3dmaps.data.wikidata.WikidataDetails
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

data class PinDetails(
    val poi: Poi,
    val address: String?,
    val description: String?,
    val descriptionSource: String?,
    val groundElevationMeters: Double?,
    val openingHours: String?,
    val website: String?,
    val wikidata: WikidataDetails? = null,
    val photo: CommonsPhoto? = null,
    val wikipediaArticleUrl: String? = null,
    val descriptionShortened: Boolean = false,
    val elevationFromGsi: Boolean = false,
) {
    internal val osmCuisine get() = tag("cuisine")?.replace(";", "・")

    internal fun facts(loading: Boolean = false): List<PinFact> = buildList {
        poi.heightMeters?.roundToInt()?.let { height ->
            add(when (poi.heightSource) {
                HeightSource.WIKIDATA -> PinFact("高さ $height m（Wikidata）", PinFactSource.WIKIDATA)
                HeightSource.OSM_TAG -> PinFact("高さ $height m（OSM）", PinFactSource.OSM)
                HeightSource.VECTOR_TILE -> PinFact("高さ $height m（OpenMapTiles）", PinFactSource.OPEN_MAP_TILES)
                HeightSource.LEVELS -> PinFact("約 $height m", PinFactSource.OSM)
                HeightSource.DEFAULT -> PinFact("約 $height m（既定値）")
                null -> PinFact("高さ $height m")
            })
        }
        val item = wikidata
        fun field(label: String, wiki: String?, osm: String? = null) {
            if (wiki != null) add(PinFact("$label $wiki", PinFactSource.WIKIDATA))
            else if (osm != null) add(PinFact("$label $osm", PinFactSource.OSM))
        }

        val inception = item?.inception?.yearLabel()
        val opening = item?.opening?.yearLabel()
        val date = when {
            inception != null && inception == opening -> "創設・開業 $opening"
            inception != null && opening != null -> "成立 $inception / 開業 $opening"
            inception != null -> "成立 $inception"
            opening != null -> "開業 $opening"
            else -> null
        }
        if (date != null) add(PinFact(date, PinFactSource.WIKIDATA))
        else tag("start_date")?.let { start ->
            val year = if (ISO_OSM_DATE.matches(start)) start.take(4) + "年" else start
            add(PinFact("成立 $year", PinFactSource.OSM))
        }
        field("地上階数", item?.levels?.floorLabel(), tag("building:levels")?.toBigDecimalOrNull()
            ?.takeIf { it.signum() >= 0 }?.floorLabel())
        field("設計者", item?.architects?.names(), tag("architect"))
        val operators = item?.operators?.names()
        val osmOperator = tag("operator")
        if (operators != null || osmOperator != null) field("運営者", operators, osmOperator)
        else field("所有者", item?.owners?.names())
        field("指定", item?.designations?.names(), listOfNotNull(tag("heritage"), tag("heritage:operator")).names())
        field("利用者数", item?.ridership?.label())
        field("来場者数", item?.visitors?.label())
        field("接続路線", item?.lines?.names())
        if (!loading) {
            openingHours?.let { add(PinFact("営業時間 $it", PinFactSource.OSM)) }
            field("電話", null, tag("phone"))
            if (item?.website != null) add(PinFact(item.website, PinFactSource.WIKIDATA))
            else website?.let { add(PinFact(it, PinFactSource.OSM)) }
            address?.let { add(PinFact(it)) }
        }
        (groundElevationMeters ?: poi.groundElevationMeters)?.roundToInt()?.let {
            val source = when {
                elevationFromGsi -> PinFactSource.GSI
                tag("ele") != null -> PinFactSource.OSM
                else -> null
            }
            add(PinFact("標高 $it m", source))
        }
    }.take(6)

    private fun tag(key: String) = poi.tags[key]?.trim()?.takeIf(String::isNotEmpty)

    private fun List<String>.names() = takeIf(List<String>::isNotEmpty)?.joinToString("・")

    private fun BigDecimal.floorLabel() = "${stripTrailingZeros().toPlainString()} 階"

    private fun WikidataDate.yearLabel() = if (year > 0) "${year}年" else "紀元前${1L - year}年"

    private fun WikidataCount.label(): String {
        val number = NumberFormat.getNumberInstance(Locale.JAPAN).apply {
            maximumFractionDigits = amount.stripTrailingZeros().scale().coerceAtLeast(0)
        }.format(amount)
        return "$number 人" + (date?.let { "（${it.yearLabel()}）" } ?: "")
    }

    private companion object {
        val ISO_OSM_DATE = Regex("[0-9]{4}(-[0-9]{2}){0,2}")
    }
}

internal data class PinFact(val text: String, val source: PinFactSource? = null)

internal enum class PinFactSource { WIKIDATA, OSM, OPEN_MAP_TILES, GSI }
