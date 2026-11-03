package com.prady.proxmie.domain.repository

import com.prady.proxmie.core.common.Result
import com.prady.proxmie.domain.model.SignInInput
import com.prady.proxmie.domain.model.UserSession
import kotlinx.coroutines.flow.Flow

/** Domain contract — ViewModels depend only on this, never on Ktor. */
interface AuthRepository {
    suspend fun signIn(input: SignInInput): Result<UserSession>
    fun observeSession(): Flow<UserSession?>
    suspend fun signOut()
}
