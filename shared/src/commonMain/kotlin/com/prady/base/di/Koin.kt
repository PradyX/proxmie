package com.prady.base.di

import com.prady.base.core.common.DefaultDispatcherProvider
import com.prady.base.core.common.DispatcherProvider
import com.prady.base.core.database.ApiCache
import com.prady.base.core.database.CacheStore
import com.prady.base.core.database.createDatabase
import com.prady.base.core.datastore.UserSessionStore
import com.prady.base.core.network.ApiService
import com.prady.base.core.network.createHttpClient
import com.prady.base.data.repository.AuthRepositoryImpl
import com.prady.base.domain.repository.AuthRepository
import com.prady.base.domain.usecase.ObserveSessionUseCase
import com.prady.base.domain.usecase.SignInUseCase
import com.prady.base.presentation.screens.auth.AuthViewModel
import com.prady.base.presentation.screens.home.HomeViewModel
import com.prady.base.presentation.screens.splash.SplashViewModel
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

    // Domain + data
    single<AuthRepository> { AuthRepositoryImpl(api = get(), sessionStore = get(), dispatchers = get()) }
    factory { SignInUseCase(get()) }
    factory { ObserveSessionUseCase(get()) }

    // Presentation
    viewModel { SplashViewModel(get()) }
    viewModel { AuthViewModel(get()) }
    viewModel { HomeViewModel(get()) }
}

/** Starts Koin with the shared graph (used directly on iOS). */
fun initKoin(): KoinApplication = startKoin {
    modules(appModules())
}
