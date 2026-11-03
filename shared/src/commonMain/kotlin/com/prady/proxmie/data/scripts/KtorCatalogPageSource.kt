package com.prady.proxmie.data.scripts

import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.connections.ConnectionProblem
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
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
 * The page URL is a parameter because the upstream page has not been verified
 * from this branch yet: the parser reads a Next.js Flight page, while the
 * Flutter app reads the `community-scripts.org` JSON API. The default points
 * at the public docs site that serves the Flight payload the parser expects;
 * if it 404s, the catalog read fails with the kept-catalog message instead of
 * guessing another URL.
 */
class KtorCatalogPageSource(
    private val pageUrl: String = DefaultPageUrl,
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

    override suspend fun page(etag: String?): CatalogPage {
        try {
            val response = client.get {
                url(pageUrl)
                if (etag != null) header(HttpHeaders.IfNoneMatch, etag)
            }
            if (response.status == HttpStatusCode.NotModified) {
                return CatalogPage(body = null, etag = etag)
            }
            if (response.status.value !in 200..299) {
                throw catalogFailure("The catalog answered ${response.status.value}.")
            }
            val body = response.bodyAsText()
            if (body.length > CommunityScriptsParser.MaxBytes) throw catalogFailure(
                "The catalog page was larger than expected.",
            )
            return CatalogPage(
                body = body,
                etag = response.headers[HttpHeaders.ETag],
            )
        } catch (failure: ConnectionFailure) {
            throw failure
        } catch (_: Exception) {
            throw catalogFailure("The catalog could not be reached.")
        }
    }

    private fun catalogFailure(message: String) = ConnectionFailure(
        ConnectionProblem.response,
        "$message Your last usable catalog is still available.",
    )

    companion object {
        const val DefaultPageUrl = "https://community-scripts.github.io/ProxmoxVE/"
    }
}
