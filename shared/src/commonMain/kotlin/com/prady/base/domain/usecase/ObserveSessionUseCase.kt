package com.prady.base.domain.usecase

import com.prady.base.domain.model.UserSession
import com.prady.base.domain.repository.AuthRepository
import kotlinx.coroutines.flow.Flow

class ObserveSessionUseCase(
    private val repository: AuthRepository,
) {
    operator fun invoke(): Flow<UserSession?> = repository.observeSession()
}
