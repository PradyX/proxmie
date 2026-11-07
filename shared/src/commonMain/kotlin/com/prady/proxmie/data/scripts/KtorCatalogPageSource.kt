package com.prady.proxmie.data.scripts

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.url
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode

/**
 * Fetches the public Community Scripts catalog page. A default-constructed
 * engine, redirects off, no auth: this client never sees a server address, a
 * ticket or a fingerprint, and a redirect is refused rather than followed.
 *
 * Conditional headers make a refresh cheap: a 304 keeps the saved entries and
 * only advances the checked time. The response bounds and messages follow
 * Flutter's `PublicCatalogRepository`.
 */
class KtorCatalogPageSource(
    private val pageUrl: String = CommunityScriptsParser.SourceUrl,
    engine: HttpClientEngineFactory<*>? = null,
) : CatalogPageSource {
    private val client: HttpClient = if (engine == null) {
        HttpClient {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 15_000 }
        }
    } else {
        HttpClient(engine) {
            followRedirects = false
            install(HttpTimeout) { requestTimeoutMillis = 15_000 }
        }
    }

    override suspend fun page(etag: String?, lastModified: String?): CatalogPage {
        try {
            val response = client.get {
                url(pageUrl)
                if (etag != null) header(HttpHeaders.IfNoneMatch, etag)
                if (lastModified != null) header(HttpHeaders.IfModifiedSince, lastModified)
            }
            val responseEtag = CommunityScriptsParser.safeValidator(response.headers[HttpHeaders.ETag])
            val responseModified =
                CommunityScriptsParser.safeValidator(response.headers[HttpHeaders.LastModified])
            if (response.status == HttpStatusCode.NotModified) {
                return CatalogPage(
                    body = null,
                    etag = responseEtag ?: etag,
                    lastModified = responseModified ?: lastModified,
                    notModified = true,
                )
            }
            if (response.status.value !in 200..299) {
                val retry = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull()
                    ?.coerceIn(30, 86_400)
                throw ConnectionFailure(
                    ConnectionProblem.response,
                    if (response.status == HttpStatusCode.TooManyRequests) {
                        "The catalog is limiting requests. Wait before refreshing again."
                    } else {
                        "The catalog is temporarily unavailable. Your last usable catalog was kept."
                    },
                    httpStatus = response.status.value,
                    retryAfterSeconds = retry,
                )
            }
            val contentType = response.headers[HttpHeaders.ContentType]
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase()
            if (contentType?.startsWith("text/html") != true) {
                throw CommunityScriptsParser.changed
            }
            val body = response.bodyAsText()
            if (body.encodeToByteArray().size > CommunityScriptsParser.MaxBytes) {
                throw catalogFailure("The catalog page was larger than expected.")
            }
            return CatalogPage(
                body = body,
                etag = responseEtag,
                lastModified = responseModified,
            )
        } catch (failure: ConnectionFailure) {
            throw failure
        } catch (_: HttpRequestTimeoutException) {
            throw catalogFailure(
                "The catalog did not answer in time. Your last usable catalog is still available.",
            )
        } catch (_: Exception) {
            throw catalogFailure(
                "The catalog could not be reached. Check your internet connection and try again.",
            )
        }
    }

    private fun catalogFailure(message: String) = ConnectionFailure(
        ConnectionProblem.response,
        message,
    )

    companion object {
        const val DefaultPageUrl = CommunityScriptsParser.SourceUrl
    }
}
