package com.prady.proxmie.core.network

import io.ktor.client.HttpClient

/**
 * Backend API definition. Add typed endpoints per feature, e.g.:
 *
 * ```kotlin
 * suspend fun signIn(body: SignInRequestDto): SignInResponseDto =
 *     client.post("auth/signin") { setBody(body) }.body()
 * ```
 * ([io.ktor.client.request.post], `setBody`, `[io.ktor.client.call.body]`.)
 *
 * Base URL comes from [AppConfig]; instance creation lives in
 * `di` (`createHttpClient` + Koin `single { ApiService(get()) }`).
 */
class ApiService(val client: HttpClient)
