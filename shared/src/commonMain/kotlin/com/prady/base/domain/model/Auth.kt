package com.prady.base.domain.model

/** Pure domain models — no serialization annotations, no platform types. */
data class SignInInput(
    val email: String,
    val password: String,
)

data class UserSession(
    val token: String,
    val userType: String = "",
)
