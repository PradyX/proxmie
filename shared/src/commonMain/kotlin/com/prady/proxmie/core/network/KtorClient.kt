package com.prady.proxmie.core.network

import com.prady.proxmie.core.datastore.UserSessionStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.DefaultRequest
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.Json

/** Platform engine — OkHttp on Android, Darwin on iOS. */
expect fun platformEngine(): HttpClientEngineFactory<*>

private class AuthConfig {
    lateinit var sessionStore: UserSessionStore
}

/** Adds `Authorization: Bearer <token>` when a session exists. */
private val AuthPlugin = createClientPlugin("AuthPlugin", ::AuthConfig) {
    val store = pluginConfig.sessionStore
    onRequest { request, _ ->
        store.authToken.firstOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { request.headers.append(HttpHeaders.Authorization, "Bearer $it") }
    }
}

private object ConsoleLogger : Logger {
    override fun log(message: String) = println("Ktor: $message")
}

/** Shared client: JSON, timeouts, auth, BODY logging. Engine is per-platform. */
fun createHttpClient(appSessionStore: UserSessionStore, json: Json): HttpClient =
    HttpClient(platformEngine()) {
        install(ContentNegotiation) { json(json) }
        install(Logging) {
            logger = ConsoleLogger
            level = LogLevel.BODY
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 60_000
            connectTimeoutMillis = 60_000
            socketTimeoutMillis = 60_000
        }
        install(AuthPlugin) { sessionStore = appSessionStore }
        install(DefaultRequest) {
            url(AppConfig.API_URL)
            contentType(ContentType.Application.Json)
        }
    }
