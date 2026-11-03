package com.prady.base.presentation.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.base.domain.model.UserSession
import com.prady.base.domain.repository.AuthRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(
    private val repository: AuthRepository,
) : ViewModel() {

    val session: kotlinx.coroutines.flow.StateFlow<UserSession?> =
        repository.observeSession()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun signOut() {
        viewModelScope.launch { repository.signOut() }
    }
}
