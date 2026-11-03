package com.prady.base.data.repository

import com.prady.base.core.common.DispatcherProvider
import com.prady.base.core.common.Result
import com.prady.base.core.datastore.UserSessionStore
import com.prady.base.core.network.ApiService
import com.prady.base.core.network.safeCall
import com.prady.base.domain.model.SignInInput
import com.prady.base.domain.model.UserSession
import com.prady.base.domain.repository.AuthRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/**
 * Data implementation of [AuthRepository].
 *
 * Currently stubs the network call. Wire the real endpoint into [ApiService]
 * and map DTO -> domain here.
 */
class AuthRepositoryImpl(
    private val api: ApiService,
    private val sessionStore: UserSessionStore,
    private val dispatchers: DispatcherProvider,
) : AuthRepository {

    override suspend fun signIn(input: SignInInput): Result<UserSession> =
        withContext(dispatchers.io) {
            // TODO: replace with real call, e.g.
            // safeCall { api.signIn(SignInRequestDto(input.email, input.password)) }
            //   .map { it.toDomain() }.also { sessionStore.saveAuthToken(...) }
            safeCall {
                // Placeholder so the new graph runs end-to-end today.
                UserSession(token = "demo-token-for-${input.email}", userType = "customer")
            }.also { result ->
                if (result is Result.Success) {
                    sessionStore.saveAuthToken(result.data.token)
                    sessionStore.saveUserType(result.data.userType)
                }
            }
        }

    override fun observeSession(): Flow<UserSession?> =
        combine(sessionStore.authToken, sessionStore.userType) { token, type ->
            token?.let { UserSession(token = it, userType = type.orEmpty()) }
        }

    override suspend fun signOut() {
        withContext(dispatchers.io) { sessionStore.clear() }
    }
}
