package com.prady.proxmie.core.network

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.core.common.UiText
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

/** Maps Ktor/network errors to [Result.Error] with a user-facing message. */
fun Throwable.toResultError(): Result.Error = when (this) {
    is IOException -> Result.Error(UiText.Dynamic("No internet connection. Please try again."))
    is ClientRequestException -> Result.Error(
        UiText.Dynamic("Something went wrong (HTTP ${response.status.value}). Please try again."),
    )
    is ServerResponseException -> Result.Error(
        UiText.Dynamic("Something went wrong (HTTP ${response.status.value}). Please try again."),
    )
    is SerializationException -> Result.Error(
        UiText.Dynamic("Couldn't parse the server response. Please try again."),
    )
    else -> Result.Error(UiText.Dynamic(message ?: "Something went wrong."))
}

/**
 * Cancellation is not an error: it must reach the caller so a stopped
 * screen or connection teardown actually stops the work in flight.
 */
suspend fun <T> safeCall(block: suspend () -> T): Result<T> = try {
    Result.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    e.toResultError()
}
