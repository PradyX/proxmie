package com.prady.proxmie.domain.usecase

import com.prady.proxmie.domain.model.UserSession
import com.prady.proxmie.domain.repository.AuthRepository
import kotlinx.coroutines.flow.Flow

class ObserveSessionUseCase(
    private val repository: AuthRepository,
) {
    operator fun invoke(): Flow<UserSession?> = repository.observeSession()
}
