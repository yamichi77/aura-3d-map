package io.github.yamichi77.aura3dmaps.data.wikidata

import io.github.yamichi77.aura3dmaps.data.HttpStatusException
import java.net.HttpURLConnection
import java.net.URL

// Special:FilePath redirects to the Wikimedia thumbnail CDN. The plain data transport
// deliberately does not follow redirects.
internal fun requestWikimedia(url: URL, agent: String, followRedirects: Boolean = false): ByteArray {
    val connection = url.openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = followRedirects
        connection.setRequestProperty("User-Agent", agent)
        val status = connection.responseCode
        if (status !in 200..299) {
            val retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                ?: connection.getHeaderFieldDate("Retry-After", -1L).takeIf { it >= 0 }?.let {
                    ((it - System.currentTimeMillis()).coerceAtLeast(0) + 999) / 1_000
                }
            throw HttpStatusException(status, retryAfter)
        }
        return connection.inputStream.use { it.readBytes() }
    } finally {
        connection.disconnect()
    }
}
