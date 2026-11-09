package com.prady.proxmie.presentation.screens.scripts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.prady.proxmie.data.scripts.CatalogRead
import com.prady.proxmie.data.scripts.CommunityScriptsParser
import com.prady.proxmie.data.scripts.CommunityScriptsRepository
import com.prady.proxmie.data.scripts.ScriptFavoritesSnapshot
import com.prady.proxmie.data.scripts.ScriptFavoritesStore
import com.prady.proxmie.domain.connections.ConnectionFailure
import com.prady.proxmie.domain.scripts.CommunityScript
import com.prady.proxmie.domain.scripts.CommunityScriptCatalog
import com.prady.proxmie.domain.scripts.InstallPlan
import com.prady.proxmie.domain.scripts.ScriptTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Instant

data class ScriptsCatalogUiState(
    val catalog: CommunityScriptCatalog? = null,
    val loading: Boolean = false,
    val failure: String? = null,
    val query: String = "",
    val category: String? = null,
    val target: ScriptTarget? = null,
    val cacheWarning: String? = null,
    val retryAt: Instant? = null,
    val plan: InstallPlan? = null,
    val favorites: Set<String> = emptySet(),
    val favoritesReady: Boolean = false,
    val favoritesSaving: Boolean = false,
    val favoritesError: String? = null,
    val favoritesOnly: Boolean = false,
) {
    /** Search and category together, so a chip never promises a hidden row. */
    val visible: List<CommunityScript>
        get() = (catalog?.scripts ?: emptyList()).filter { script ->
            (!favoritesOnly || favorites.contains(script.slug)) &&
                (category == null || script.categories.contains(category)) &&
                (target == null || script.target == target) &&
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
    private val favoritesStore: ScriptFavoritesStore,
) : ViewModel() {
    private val _state = MutableStateFlow(ScriptsCatalogUiState())
    val state: StateFlow<ScriptsCatalogUiState> = _state.asStateFlow()
    private var favoritesWritable = true

    init {
        loadCatalog { repository.load() }
        loadFavorites()
    }

    fun refresh() = loadCatalog { repository.refresh() }

    private fun loadCatalog(read: suspend () -> CatalogRead) {
        if (_state.value.loading) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true, failure = null) }
            try {
                val result = read()
                _state.update {
                    it.copy(
                        catalog = result.catalog ?: it.catalog,
                        loading = false,
                        failure = result.failure,
                        cacheWarning = result.cacheWarning,
                        retryAt = result.retryAt,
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

    fun setTarget(target: ScriptTarget?) {
        _state.update { it.copy(target = target) }
    }

    fun setFavoritesOnly(favoritesOnly: Boolean) {
        _state.update { it.copy(favoritesOnly = favoritesOnly) }
    }

    /**
     * Port of Flutter's `ScriptFavoritesController.toggle`: writes are
     * serialized, the previous set stays visible until the save is read back,
     * and a record that could not be read disables writes instead of being
     * silently reset.
     */
    fun toggleFavorite(slug: String) {
        val current = _state.value
        if (!current.favoritesReady ||
            current.favoritesSaving ||
            !favoritesWritable ||
            !CommunityScriptsParser.validSlug(slug)
        ) {
            return
        }
        val previous = current.favorites
        val next = previous.toMutableSet()
        if (!next.remove(slug)) next.add(slug)
        if (next.size > ScriptFavoritesStore.MaxSlugs) {
            _state.update {
                it.copy(
                    favoritesError = "You can save up to " +
                        "${ScriptFavoritesStore.MaxSlugs} script favorites.",
                )
            }
            return
        }
        _state.update { it.copy(favoritesSaving = true, favoritesError = null) }
        viewModelScope.launch {
            try {
                favoritesStore.save(next)
                _state.update {
                    it.copy(
                        favorites = next,
                        favoritesSaving = false,
                        favoritesError = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _state.update {
                    it.copy(
                        favoritesSaving = false,
                        favoritesError = "The favorite could not be saved. Try again.",
                    )
                }
            }
        }
    }

    private fun loadFavorites() {
        viewModelScope.launch {
            val snapshot = try {
                favoritesStore.load()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ScriptFavoritesSnapshot(
                    readable = false,
                    problem = "Saved script favorites could not be read. They were preserved.",
                )
            }
            favoritesWritable = snapshot.readable
            _state.update {
                it.copy(
                    favorites = snapshot.slugs,
                    favoritesReady = true,
                    favoritesError = snapshot.problem,
                )
            }
        }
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
