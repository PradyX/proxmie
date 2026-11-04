package com.prady.proxmie.presentation.screens.scripts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.scripts.CommunityScriptsRepository
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.InstallPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ScriptsCatalogUiState(
    val catalog: CommunityScriptCatalog? = null,
    val loading: Boolean = false,
    val failure: String? = null,
    val query: String = "",
    val category: String? = null,
    val plan: InstallPlan? = null,
) {
    /** Search and category together, so a chip never promises a hidden row. */
    val visible: List<CommunityScript>
        get() = (catalog?.scripts ?: emptyList()).filter { script ->
            (category == null || script.categories.contains(category)) &&
                (
                    query.isBlank() ||
                        script.name.contains(query, ignoreCase = true) ||
                        script.slug.contains(query, ignoreCase = true) ||
                        script.description.contains(query, ignoreCase = true)
                    )
        }
}

/**
 * The public Community Scripts catalog on its own, matching Flutter's
 * `/scripts` section. Reading is a public page; staging an install resolves the
 * validated source into the exact command and shows it. Nothing is executed.
 */
class ScriptsCatalogViewModel(
    private val repository: CommunityScriptsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ScriptsCatalogUiState())
    val state: StateFlow<ScriptsCatalogUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, failure = null) }
            try {
                val catalog = repository.refresh()
                _state.update { it.copy(catalog = catalog, loading = false) }
            } catch (failure: ConnectionFailure) {
                _state.update {
                    it.copy(
                        loading = false,
                        failure = failure.message ?: "The catalog could not be read.",
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(loading = false, failure = "The catalog could not be read.")
                }
            }
        }
    }

    fun setQuery(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun setCategory(category: String?) {
        _state.update { it.copy(category = category) }
    }

    /** Resolves one script to its validated command; failures stay in the UI. */
    fun stage(slug: String) {
        val catalog = _state.value.catalog ?: return
        try {
            _state.update { it.copy(plan = repository.installPlan(catalog, slug)) }
        } catch (failure: ConnectionFailure) {
            _state.update {
                it.copy(failure = failure.message ?: "This script cannot be staged.")
            }
        }
    }

    fun dismissPlan() {
        _state.update { it.copy(plan = null) }
    }
}
