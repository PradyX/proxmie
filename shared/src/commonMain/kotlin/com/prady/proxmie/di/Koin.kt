package com.prady.proxmie.di

import com.prady.proxmie.core.common.DefaultDispatcherProvider
import com.prady.proxmie.core.common.DispatcherProvider
import com.prady.proxmie.core.database.ApiCache
import com.prady.proxmie.core.database.CacheStore
import com.prady.proxmie.core.secure.SecureStorage
import com.prady.proxmie.core.secure.platformSecureStorage
import com.prady.proxmie.data.connections.ConnectionStore
import com.prady.proxmie.data.connections.KtorProxmoxTransport
import com.prady.proxmie.data.connections.ProxmoxClient
import com.prady.proxmie.data.connections.ProxmoxTransport
import com.prady.proxmie.data.connections.SecureConnectionStore
import com.prady.proxmie.core.database.createDatabase
import com.prady.proxmie.core.datastore.UserSessionStore
import com.prady.proxmie.core.network.ApiService
import com.prady.proxmie.core.network.createHttpClient
import com.prady.proxmie.data.repository.AuthRepositoryImpl
import com.prady.proxmie.domain.repository.AuthRepository
import com.prady.proxmie.domain.usecase.ObserveSessionUseCase
import com.prady.proxmie.domain.usecase.SignInUseCase
import com.prady.proxmie.presentation.screens.auth.AuthViewModel
import com.prady.proxmie.presentation.screens.splash.SplashViewModel
import kotlinx.serialization.json.Json
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

/**
 * Shared Koin graph — the KMP equivalent of the Hilt modules.
 * Platform entry points (`initKoinAndroid` / `initKoinIOS`) add their
 * context and start this graph.
 */
fun appModules() = module {
    single<DispatcherProvider> { DefaultDispatcherProvider() }

    single {
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }
    }

    // Network (Ktor + auth plugin)
    single { UserSessionStore() }
    single { createHttpClient(appSessionStore = get(), json = get()) }
    single { ApiService(get()) }

    // Database (SQLDelight offline cache)
    single { createDatabase() }
    single { CacheStore(get()) }
    single { ApiCache(store = get(), json = get(), dispatchers = get()) }

    // Proxmox connection (ticket auth, pinned TLS, platform secure storage)
    single<SecureStorage> { platformSecureStorage() }
    single<ConnectionStore> { SecureConnectionStore(get()) }
    single<ProxmoxTransport> { KtorProxmoxTransport(get()) }
    single { ProxmoxClient(get()) }

    single { com.prady.proxmie.data.connections.LiveConnectionController(get(), get()) }
    single { com.prady.proxmie.data.operations.GuestOperationsRepository(get()) }

    // Proxmox read path (nodes, guests, storage) behind the offline cache
    single { com.prady.proxmie.data.inventory.ResourceParser() }
    single { com.prady.proxmie.data.inventory.InventoryRepository(get(), get(), get()) }

    // Domain + data
    single<AuthRepository> { AuthRepositoryImpl(api = get(), sessionStore = get(), dispatchers = get()) }
    factory { SignInUseCase(get()) }
    factory { ObserveSessionUseCase(get()) }

    // Presentation
    viewModel { SplashViewModel(get()) }
    viewModel { AuthViewModel(get()) }
    viewModel { com.prady.proxmie.presentation.screens.connections.ConnectionsViewModel(get()) }
    viewModel { com.prady.proxmie.presentation.screens.inventory.InventoryViewModel(get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.operations.GuestActionsViewModel(get(), get()) }
}

/** Starts Koin with the shared graph (used directly on iOS). */
fun initKoin(): KoinApplication = startKoin {
    modules(appModules())
}
