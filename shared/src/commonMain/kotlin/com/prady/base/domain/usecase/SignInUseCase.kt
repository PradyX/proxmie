package com.prady.base.domain.usecase

import com.prady.base.core.common.Result
import com.prady.base.core.common.UiText
import com.prady.base.domain.model.SignInInput
import com.prady.base.domain.model.UserSession
import com.prady.base.domain.repository.AuthRepository

/**
 * Example use-case: validates input, then delegates to the repository.
 * ViewModels call use-cases (not repositories) so business rules stay testable.
 */
class SignInUseCase(
    private val repository: AuthRepository,
) {
    suspend operator fun invoke(input: SignInInput): Result<UserSession> {
        if (!input.email.contains("@")) {
            return Result.Error(UiText.Dynamic("Please enter a valid email address."))
        }
        if (input.password.length < 6) {
            return Result.Error(UiText.Dynamic("Password must be at least 6 characters."))
        }
        return repository.signIn(input)
    }
}
