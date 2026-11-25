package io.github.yamichi77.aura3dmaps.data.osm

import io.github.yamichi77.aura3dmaps.data.Clock
import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import io.github.yamichi77.aura3dmaps.data.SystemDataClock
import io.github.yamichi77.aura3dmaps.data.requestBytes
import io.github.yamichi77.aura3dmaps.data.userAgent
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

fun interface OverpassTransport {
    suspend fun post(endpoint: URL, userAgent: String, query: String): String
}

class OverpassClient(
    versionName: String,
    private val endpoint: URL = URL("https://overpass-api.de/api/interpreter"),
    private val clock: Clock = SystemDataClock,
    private val transport: OverpassTransport = OverpassTransport { url, agent, query ->
        val form = "data=" + URLEncoder.encode(query, Charsets.UTF_8.name())
        requestBytes(url, agent, form.toByteArray(), readTimeoutMillis = 90_000).toString(Charsets.UTF_8)
    },
) {
    private val userAgent = userAgent(versionName)
    private val mutex = Mutex()

    suspend fun query(query: String): String = mutex.withLock {
        for (waitMillis in listOf(10_000L, 30_000L, 60_000L)) {
            try {
                return@withLock transport.post(endpoint, userAgent, query)
            } catch (e: HttpStatusException) {
                if (e.status !in setOf(429, 502, 504)) throw e
            } catch (_: SocketTimeoutException) {
                // Retry when the server takes too long to respond.
            }
            clock.sleep(waitMillis)
        }
        transport.post(endpoint, userAgent, query)
    }
}
