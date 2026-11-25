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
import com.prady.proxmie.data.notifications.AlertMonitor
import com.prady.proxmie.data.notifications.AlertStream
import com.prady.proxmie.domain.notifications.AlertNotificationDelivery
import com.prady.proxmie.domain.notifications.platformAlertNotificationDelivery
import com.prady.proxmie.presentation.navigation.NotificationLaunch
import com.prady.proxmie.presentation.screens.splash.SplashViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import org.koin.core.KoinApplication
import org.koin.core.context.startKoin
import org.koin.core.qualifier.named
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
    single { com.prady.proxmie.data.changes.GuestChangesRepository(get()) }
    single { com.prady.proxmie.data.console.ConsoleRepository(get()) }
    single<com.prady.proxmie.data.console.ConsoleSocketFactory> {
        com.prady.proxmie.data.console.KtorConsoleSocketFactory()
    }
    single {
        com.prady.proxmie.data.console.SpiceLinkClient(
            com.prady.proxmie.data.console.spiceLinkEngine(),
        )
    }
    single<com.prady.proxmie.domain.console.SpiceLinker> { get<com.prady.proxmie.data.console.SpiceLinkClient>() }
    single<com.prady.proxmie.data.console.SpiceTunnel> { get<com.prady.proxmie.data.console.SpiceLinkClient>() }
    single<com.prady.proxmie.data.console.SpiceSessionOpener> {
        com.prady.proxmie.data.console.SpiceChannelClient(
            get<com.prady.proxmie.data.console.SpiceTunnel>(),
            com.prady.proxmie.domain.console.spiceTicketEncryptor(),
        )
    }
    single<com.prady.proxmie.data.scripts.CatalogPageSource> {
        com.prady.proxmie.data.scripts.KtorCatalogPageSource()
    }
    single<com.prady.proxmie.data.scripts.CatalogStore> {
        com.prady.proxmie.data.scripts.PreferenceCatalogStore(get())
    }
    single<com.prady.proxmie.data.scripts.CatalogIconCache> {
        com.prady.proxmie.data.scripts.PreferenceCatalogIconCache(get())
    }
    single<com.prady.proxmie.data.scripts.CatalogIconRepository> {
        com.prady.proxmie.data.scripts.KtorCatalogIconRepository(get())
    }
    single {
        com.prady.proxmie.data.scripts.CommunityScriptsRepository(
            get(), get<com.prady.proxmie.data.scripts.CatalogStore>(),
        )
    }
    single<com.prady.proxmie.data.scripts.InstallRunner> {
        com.prady.proxmie.data.scripts.CommunityScriptInstallRunner()
    }
    single { com.prady.proxmie.data.scripts.UpstreamRunStore(get()) }
    single { com.prady.proxmie.data.scripts.ScriptFavoritesStore(get()) }
    single<com.prady.proxmie.data.preferences.PreferenceStore> {
        com.prady.proxmie.data.preferences.SqlPreferenceStore(get())
    }
    single<com.prady.proxmie.domain.updates.AppUpdateGateway> {
        com.prady.proxmie.domain.updates.platformAppUpdateGateway()
    }
    single { com.prady.proxmie.data.updates.AppUpdateController(get(), get()) }
    single { com.prady.proxmie.data.support.StarPromptController(store = get()) }
    single { com.prady.proxmie.data.appearance.AppearanceRepository(get()) }
    single { com.prady.proxmie.data.history.OperationHistoryStore(store = get()) }
    single { com.prady.proxmie.data.changes.CloudInitPresetStore(store = get()) }
    single { com.prady.proxmie.data.services.ServiceLinkStore(store = get()) }
    single<com.prady.proxmie.data.services.ServiceIconSource> {
        com.prady.proxmie.data.services.ServiceIconStore(get())
    }
    single {
        com.prady.proxmie.data.services.ServiceIconLibrary(
            source = get(),
            catalogLoader = {
                com.prady.proxmie.resources.Res
                    .readBytes("files/service_icons.json")
                    .decodeToString()
            },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
    single { com.prady.proxmie.data.monitoring.ObserverStore(storage = get(), json = get()) }
    single<com.prady.proxmie.data.monitoring.ObserverTransport> {
        com.prady.proxmie.data.monitoring.KtorObserverTransport(json = get())
    }
    single { com.prady.proxmie.data.monitoring.ObserverClient(get()) }
    single { com.prady.proxmie.data.notifications.NotificationPreferencesStore(store = get()) }
    single { com.prady.proxmie.data.companion.MaintenanceStore(store = get()) }
    single { com.prady.proxmie.data.companion.GuestPinStore(store = get()) }
    single { com.prady.proxmie.data.companion.GuestFilterStore(store = get()) }
    single { com.prady.proxmie.data.companion.VisitMarkerStore(store = get()) }
    single { com.prady.proxmie.data.companion.JournalEvidenceStore() }
    single<com.prady.proxmie.data.companion.BackupEvidenceSource> {
        val inventory = get<com.prady.proxmie.data.inventory.InventoryReadCoordinator>()
        com.prady.proxmie.data.companion.BackupEvidenceRepository(get(), get(), get()) {
            inventory.latest.value?.inventory
        }
    }
    single { com.prady.proxmie.data.notifications.AlertStore(store = get()) }
    single { com.prady.proxmie.data.notifications.NotificationClearStore(store = get()) }
    single<com.prady.proxmie.data.connections.ConnectionRemover> {
        com.prady.proxmie.data.connections.ConnectionRemoval(
            live = get(),
            alerts = get(),
            preferences = get(),
            delivery = get(),
            reports = get(),
            history = get(),
            restoreJournal = get(),
            presets = get(),
        )
    }
    single<com.prady.proxmie.data.notifications.AlertDeliveryStore> {
        com.prady.proxmie.data.notifications.SecureAlertDeliveryStore(
            storage = get(),
            json = get(),
        )
    }
    single<com.prady.proxmie.data.notifications.AlertBackgroundReportStore> {
        com.prady.proxmie.data.notifications.SecureAlertBackgroundReportStore(
            storage = get(),
            json = get(),
        )
    }
    single<com.prady.proxmie.domain.notifications.AlertPlatformCapabilities> {
        com.prady.proxmie.domain.notifications.alertPlatformCapabilities()
    }
    single<com.prady.proxmie.domain.notifications.AlertBackgroundScheduler> {
        com.prady.proxmie.domain.notifications.platformAlertBackgroundScheduler()
    }
    single<AlertNotificationDelivery>(named("nativeAlertDelivery")) {
        platformAlertNotificationDelivery()
    }
    single<AlertNotificationDelivery> {
        com.prady.proxmie.data.notifications.PreferenceGatedAlertNotificationDelivery(
            native = get(named("nativeAlertDelivery")),
            store = get(),
            live = get(),
            headless = false,
        )
    }
    single {
        com.prady.proxmie.data.notifications.AlertDeliveryController(
            store = get(),
            native = get(named("nativeAlertDelivery")),
            live = get(),
            scheduler = get(),
            reports = get(),
            capabilities = get(),
            dispatchers = get(),
        )
    }
    single {
        com.prady.proxmie.data.notifications.BackgroundAlertCheck(
            live = get(),
            inventory = get(),
            preferencesStore = get(),
            alertStore = get(),
            historyStore = get(),
            backupSource = get(),
            nativeDelivery = get(named("nativeAlertDelivery")),
            deliveryStore = get(),
            reports = get(),
            dispatchers = get(),
        )
    }
    single {
        AlertMonitor(
            live = get(),
            inventory = get(),
            preferencesStore = get(),
            alertStore = get(),
            historyStore = get(),
            clearStore = get(),
            backupSource = get(),
            delivery = get(),
            dispatchers = get(),
        )
    }
    single<AlertStream> { get<AlertMonitor>() }
    single<com.prady.proxmie.domain.widgets.HomeWidgetPublisher> {
        com.prady.proxmie.domain.widgets.platformHomeWidgetPublisher()
    }
    single { com.prady.proxmie.presentation.navigation.WidgetLaunch() }
    single { NotificationLaunch() }
    single<com.prady.proxmie.data.services.ServiceProbe> {
        com.prady.proxmie.data.services.KtorServiceProbe()
    }

    // Proxmox read path (nodes, guests, storage) behind the offline cache
    single { com.prady.proxmie.data.inventory.ResourceParser() }
    single { com.prady.proxmie.data.inventory.InventoryRepository(get(), get(), get()) }
    single {
        com.prady.proxmie.data.inventory.InventoryReadCoordinator(
            source = get<com.prady.proxmie.data.inventory.InventoryRepository>(),
        )
    }
    single<com.prady.proxmie.data.inventory.InventorySource> {
        get<com.prady.proxmie.data.inventory.InventoryReadCoordinator>()
    }
    single { com.prady.proxmie.data.inventory.ResourceRefreshEvents() }
    single { com.prady.proxmie.data.inventory.ResourceRefreshController(get(), get(), get()) }
    single { com.prady.proxmie.data.monitoring.NodeStatusParser() }
    single { com.prady.proxmie.data.monitoring.RrdParser() }
    single { com.prady.proxmie.data.monitoring.GuestStatusParser() }
    single<com.prady.proxmie.data.inventory.GuestLiveSource> {
        com.prady.proxmie.data.inventory.GuestLiveRepository(get(), get())
    }
    single<com.prady.proxmie.data.monitoring.HistorySource> {
        com.prady.proxmie.data.monitoring.HistoryRepository(get(), get(), get())
    }
    single { com.prady.proxmie.data.storage.DiskParser() }
    single { com.prady.proxmie.data.storage.BackupJobParser() }
    single { com.prady.proxmie.data.storage.BackupActivityParser() }
    single { com.prady.proxmie.data.storage.RestoreJournal(get(), get()) }
    single { com.prady.proxmie.presentation.screens.storage.BackupJobsRefresh() }

    // Domain + data

    // Presentation
    viewModel { SplashViewModel(get()) }
    viewModel { com.prady.proxmie.presentation.screens.connections.ConnectionsViewModel(get()) }
    viewModel {
        com.prady.proxmie.presentation.screens.inventory.InventoryViewModel(get(), get(), get())
    }
    viewModel { com.prady.proxmie.presentation.screens.operations.GuestActionsViewModel(get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.operations.GuestLiveViewModel(get(), get()) }
    viewModel {
        com.prady.proxmie.presentation.screens.operations.GuestConfigurationViewModel(
            get(), get(), get(),
        )
    }
    viewModel {
        com.prady.proxmie.presentation.screens.console.ConsoleViewModel(
            get(), get(), get(), get(), get(),
        )
    }
    viewModel { com.prady.proxmie.presentation.screens.maintenance.MaintenanceViewModel(get()) }
    viewModel { com.prady.proxmie.presentation.screens.brief.LabBriefViewModel(get(), get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.brief.GuestPinsViewModel(get()) }
    viewModel { com.prady.proxmie.presentation.screens.guests.GuestFiltersViewModel(get()) }
    viewModel {
        com.prady.proxmie.presentation.screens.scripts.ScriptsViewModel(
            get(), get(), get(), get(), get(), get(), get(), get(), get(),
        )
    }
    viewModel {
        com.prady.proxmie.presentation.screens.scripts.ScriptsCatalogViewModel(get(), get())
    }
    viewModel { com.prady.proxmie.presentation.screens.nodes.NodeDetailViewModel(get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.monitoring.HistoryViewModel(get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.journal.NodeJournalViewModel(get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.activity.GuestActivityViewModel(get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.storage.StorageDetailViewModel(get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.storage.DiskSmartViewModel(get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.storage.BackupJobsViewModel(get(), get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.operations.GuestBackupsViewModel(get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.storage.BackupActivityViewModel(get(), get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.storage.RestoreViewModel(get(), get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.storage.TaskLogViewModel(get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.storage.BackupJobEditorViewModel(get(), get(), get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.history.HistoryViewModel(get()) }
    viewModel { com.prady.proxmie.presentation.screens.history.NotificationsViewModel(get()) }
    viewModel { com.prady.proxmie.presentation.screens.notifications.NotificationPreferencesViewModel(get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.monitoring.ObserverSetupViewModel(get(), get()) }
    viewModel { com.prady.proxmie.presentation.screens.settings.SettingsViewModel(get(), get()) }
    viewModel {
        com.prady.proxmie.presentation.screens.services.ServiceLinksViewModel(
            get(), get(), get(), get(), get(),
        )
    }
}

/** Starts Koin with the shared graph (used directly on iOS). */
fun initKoin(): KoinApplication = startKoin {
    modules(appModules())
}
