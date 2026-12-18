package com.drkingbd.openbullet.data.source

import com.drkingbd.openbullet.di.DispatcherProvider
import com.drkingbd.openbullet.network.OpenBulletApiService
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Remote network data source contract for fetching remote proxy/config payloads and running HTTP probes.
 */
interface RemoteTextDataSource {
    suspend fun fetchRemoteText(url: String): Result<String>
    suspend fun runHttpProbe(url: String): Result<String>
}

class RetrofitRemoteTextDataSource(
    private val apiService: OpenBulletApiService,
    private val dispatchers: DispatcherProvider
) : RemoteTextDataSource {

    override suspend fun fetchRemoteText(url: String): Result<String> = withContext(dispatchers.io) {
        runCatching {
            val validatedUrl = requireValidHttpUrl(url)
            apiService.fetchRemoteText(validatedUrl).use { body ->
                val contentLength = body.contentLength()
                if (contentLength > MAX_REMOTE_TEXT_BYTES) {
                    throw IllegalStateException("Remote payload exceeds ${MAX_REMOTE_TEXT_BYTES / (1024 * 1024)} MB limit")
                }
                val source = body.source()
                val reachedBeyondLimit = source.request(MAX_REMOTE_TEXT_BYTES + 1L)
                if (reachedBeyondLimit && source.buffer.size > MAX_REMOTE_TEXT_BYTES) {
                    throw IllegalStateException("Remote payload exceeds ${MAX_REMOTE_TEXT_BYTES / (1024 * 1024)} MB limit")
                }
                val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
                source.buffer.clone().readString(
                    minOf(source.buffer.size, MAX_REMOTE_TEXT_BYTES),
                    charset
                )
            }
        }
    }

    override suspend fun runHttpProbe(url: String): Result<String> = withContext(dispatchers.io) {
        runCatching {
            val validatedUrl = requireValidHttpUrl(url)
            val start = System.currentTimeMillis()
            val response = apiService.probeHttpGet(validatedUrl)
            val elapsed = System.currentTimeMillis() - start
            "HTTP 200 (${elapsed}ms) | origin=${response.origin ?: "unknown"} | url=${response.url ?: validatedUrl}"
        }
    }

    companion object {
        internal const val MAX_REMOTE_TEXT_BYTES = 8L * 1024L * 1024L

        internal fun requireValidHttpUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            val parsed = trimmed.toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Invalid URL (expected http:// or https://)")
            require(parsed.scheme == "https" || parsed.scheme == "http") {
                "Unsupported URL scheme: ${parsed.scheme}"
            }
            return parsed.toString()
        }
    }
}
