package io.github.yamichi77.aura3dmaps.data

import io.github.yamichi77.aura3dmaps.geo.LatLng
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

interface Clock {
    fun nowMillis(): Long
    suspend fun sleep(millis: Long)
}

object SystemDataClock : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
    override suspend fun sleep(millis: Long) = delay(millis)
}

internal fun File.isFresh(nowMillis: Long, maxAgeMillis: Long): Boolean =
    nowMillis - lastModified() in 0..maxAgeMillis

internal fun File.writeAtomically(write: (File) -> Unit) {
    val directory = absoluteFile.parentFile!!
    Files.createDirectories(directory.toPath())
    val temporary = Files.createTempFile(directory.toPath(), ".$name-", ".tmp").toFile()
    try {
        write(temporary)
        Files.move(temporary.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temporary.toPath())
    }
}

internal class HttpStatusException(val status: Int, val retryAfterSeconds: Long? = null) : IOException("HTTP $status")

internal suspend fun requestBytes(
    url: URL,
    userAgent: String,
    form: ByteArray? = null,
    readTimeoutMillis: Int = 40_000,
): ByteArray = withContext(Dispatchers.IO) {
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = readTimeoutMillis
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", userAgent)
        if (form != null) {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            connection.setFixedLengthStreamingMode(form.size)
            connection.outputStream.use { it.write(form) }
        }
        val status = connection.responseCode
        if (status !in 200..299) {
            throw HttpStatusException(status, connection.getHeaderField("Retry-After")?.toLongOrNull())
        }
        connection.inputStream.use { it.readBytes() }
    } finally {
        connection.disconnect()
    }
}

internal fun userAgent(versionName: String) = "aura-3d-maps/$versionName (Android XR)"

internal suspend fun <T> optionalData(read: suspend () -> T): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

internal fun JSONObject.nonBlankString(key: String): String? =
    (opt(key) as? String)?.trim()?.takeIf(String::isNotEmpty)

internal fun coordinates(latitude: Double, longitude: Double): LatLng? =
    if (latitude in -90.0..90.0 && longitude in -180.0..180.0) LatLng(latitude, longitude) else null
