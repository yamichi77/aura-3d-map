package io.github.yamichi77.aura3dmaps.data.wikidata

import io.github.yamichi77.aura3dmaps.data.nonBlankString
import java.math.BigDecimal
import org.json.JSONObject

data class WikidataDetails(
    val description: String? = null,
    val types: List<String> = emptyList(),
    val inception: WikidataDate? = null,
    val opening: WikidataDate? = null,
    val levels: BigDecimal? = null,
    val architects: List<String> = emptyList(),
    val operators: List<String> = emptyList(),
    val owners: List<String> = emptyList(),
    val designations: List<String> = emptyList(),
    val ridership: WikidataCount? = null,
    val visitors: WikidataCount? = null,
    val lines: List<String> = emptyList(),
    val website: String? = null,
    val image: String? = null,
    val japaneseArticle: String? = null,
)

data class WikidataDate(val year: Int, val month: Int?, val day: Int?) : Comparable<WikidataDate> {
    override fun compareTo(other: WikidataDate): Int =
        compareValuesBy(this, other, WikidataDate::year, WikidataDate::month, WikidataDate::day)
}

data class WikidataCount(val amount: BigDecimal, val date: WikidataDate?)

internal object WikidataDetailsParser {
    private val itemProperties = listOf("P31", "P84", "P137", "P127", "P1435", "P81")
    private val timePattern = Regex("([+-][0-9]+)-([0-9]{2})-([0-9]{2})T.*")

    fun references(entity: JSONObject): List<String> = itemProperties.flatMap { itemIds(entity, it) }

    fun label(entity: JSONObject): String? = entity.optJSONObject("labels")?.let { labels ->
        labels.optJSONObject("ja")?.nonBlankString("value") ?: labels.optJSONObject("en")?.nonBlankString("value")
    }

    fun parse(entity: JSONObject, labels: Map<String, String>): WikidataDetails {
        fun names(property: String) = itemIds(entity, property).mapNotNull(labels::get).distinct()
        return WikidataDetails(
            description = entity.optJSONObject("descriptions")?.optJSONObject("ja")?.nonBlankString("value"),
            types = names("P31"),
            inception = bestValues(entity, "P571", "time", ::date).firstOrNull(),
            opening = bestValues(entity, "P1619", "time", ::date).firstOrNull(),
            levels = bestValues(entity, "P1101", "quantity", ::quantity).firstOrNull(),
            architects = names("P84"),
            operators = names("P137"),
            owners = names("P127"),
            designations = names("P1435"),
            ridership = latestCount(entity, "P3872"),
            visitors = latestCount(entity, "P1174"),
            lines = names("P81"),
            website = bestValues(entity, "P856", "string") { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }.firstOrNull(),
            image = bestValues(entity, "P18", "string") { (it as? String)?.trim()?.takeIf(String::isNotEmpty) }.firstOrNull(),
            japaneseArticle = entity.optJSONObject("sitelinks")?.optJSONObject("jawiki")?.nonBlankString("title"),
        )
    }

    private fun itemIds(entity: JSONObject, property: String): List<String> =
        bestValues(entity, property, "wikibase-entityid") { (it as? JSONObject)?.nonBlankString("id") }

    private fun date(value: Any): WikidataDate? {
        val time = value as? JSONObject ?: return null
        val precision = time.optInt("precision")
        if (precision < 9) return null
        val parts = timePattern.matchEntire(time.optString("time"))?.groupValues ?: return null
        val year = parts[1].toIntOrNull() ?: return null
        val month = if (precision >= 10) parts[2].toInt().takeIf { it in 1..12 } ?: return null else null
        val day = if (precision >= 11) parts[3].toInt().takeIf { it in 1..31 } ?: return null else null
        return WikidataDate(year, month, day)
    }

    private fun quantity(value: Any): BigDecimal? {
        val number = value as? JSONObject ?: return null
        if (number.optString("unit") != "1") return null
        return number.nonBlankString("amount")?.toBigDecimalOrNull()?.takeIf { it.signum() >= 0 }
    }

    private fun latestCount(entity: JSONObject, property: String): WikidataCount? =
        statements(entity, property).mapNotNull { statement ->
            val amount = statement.value("quantity")?.let(::quantity) ?: return@mapNotNull null
            val qualifiers = statement.optJSONObject("qualifiers")
            val latest = qualifiers?.latestDate("P585")
                ?: if (property == "P3872") qualifiers?.latestDate("P582") ?: qualifiers?.latestDate("P580") else null
            WikidataCount(amount, latest) to (statement.optString("rank") == "preferred")
        }.maxWithOrNull(compareBy({ it.first.date }, { it.second }))?.first

    private fun JSONObject.latestDate(property: String): WikidataDate? {
        val dates = optJSONArray(property) ?: return null
        return (0 until dates.length()).mapNotNull { index ->
            dates.optJSONObject(index)?.snakValue("time")?.let(::date)
        }.maxOrNull()
    }

    private fun <T : Any> bestValues(
        entity: JSONObject, property: String, type: String, decode: (Any) -> T?,
    ): List<T> {
        val values = statements(entity, property).mapNotNull { statement ->
            val value = statement.value(type)?.let(decode) ?: return@mapNotNull null
            value to (statement.optString("rank") == "preferred")
        }
        val preferred = values.filter { it.second }
        return preferred.ifEmpty { values }.map { it.first }.distinct()
    }

    private fun statements(entity: JSONObject, property: String): List<JSONObject> {
        val claims = entity.optJSONObject("claims")?.optJSONArray(property) ?: return emptyList()
        return (0 until claims.length()).mapNotNull(claims::optJSONObject)
            .filter { it.optString("rank") in setOf("preferred", "normal") }
    }

    private fun JSONObject.value(type: String): Any? = optJSONObject("mainsnak")?.snakValue(type)

    private fun JSONObject.snakValue(type: String): Any? =
        optJSONObject("datavalue")?.takeIf { it.optString("type") == type }?.opt("value")
}
