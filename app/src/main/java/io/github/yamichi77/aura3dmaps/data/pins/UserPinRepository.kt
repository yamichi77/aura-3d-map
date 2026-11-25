package io.github.yamichi77.aura3dmaps.data.pins

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.SystemDataClock
import io.github.yamichi77.aura3dmaps.data.coordinates
import io.github.yamichi77.aura3dmaps.data.writeAtomically
import io.github.yamichi77.aura3dmaps.data.model.UserPin
import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class UserPinRepository(filesDir: File, private val clock: Clock = SystemDataClock) {
    private val file = File(filesDir, "pins.json")
    private val mutex = Mutex()
    private val initial = runCatching { readPins() }
    private val mutablePins = MutableStateFlow(initial.getOrDefault(emptyList()))
    val pins: StateFlow<List<UserPin>> = mutablePins.asStateFlow()

    suspend fun add(position: LatLng): UserPin = edit { pins ->
        require(coordinates(position.lat, position.lng) != null)
        val names = pins.mapTo(mutableSetOf()) { it.name }
        val name = generateSequence(1) { it + 1 }
            .map { "PIN ${it.toString().padStart(2, '0')}" }
            .first { it !in names }
        val pin = UserPin(UUID.randomUUID().toString(), name, position, clock.nowMillis())
        (pins + pin) to pin
    }

    suspend fun rename(id: String, name: String): Boolean {
        val updated = name.trim()
        require(updated.isNotEmpty())
        return update(id) { it.copy(name = updated) }
    }

    suspend fun setShowInRealSpace(id: String, show: Boolean): Boolean =
        update(id) { it.copy(showInRealSpace = show) }

    suspend fun delete(id: String): Boolean = edit { pins ->
        val remaining = pins.filterNot { it.id == id }
        remaining to (remaining.size != pins.size)
    }

    private suspend fun update(id: String, transform: (UserPin) -> UserPin): Boolean = edit { pins ->
        pins.map { if (it.id == id) transform(it) else it } to pins.any { it.id == id }
    }

    private suspend fun <T> edit(change: (List<UserPin>) -> Pair<List<UserPin>, T>): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            initial.exceptionOrNull()?.let { throw IOException("Could not read pins.json", it) }
            val current = mutablePins.value
            val (updated, result) = change(current)
            if (updated != current) {
                file.writeAtomically { it.writeText(encode(updated)) }
                mutablePins.value = updated
            }
            result
        }
    }

    private fun readPins(): List<UserPin> {
        if (!file.exists()) return emptyList()
        val rows = JSONArray(file.readText())
        return List(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val position = requireNotNull(coordinates(row.getDouble("lat"), row.getDouble("lng")))
            UserPin(
                row.getString("id"), row.getString("name"), position, row.getLong("createdAtMillis"),
                row.optString("note", ""), row.optBoolean("showInRealSpace", true),
            )
        }
    }

    private fun encode(pins: List<UserPin>): String = JSONArray(pins.map { pin ->
        JSONObject().put("id", pin.id).put("name", pin.name)
            .put("lat", pin.position.lat).put("lng", pin.position.lng)
            .put("createdAtMillis", pin.createdAtMillis).put("note", pin.note)
            .put("showInRealSpace", pin.showInRealSpace)
    }).toString()
}
