# App Base — Clean MVVM Template

Minimal modern Android base: Jetpack Compose + Hilt + Coroutines/Flow,
Retrofit + DataStore. Clone this as the starting point for new apps.

## Stack

| Concern | Choice |
|---|---|
| UI | Jetpack Compose + Material 3 (default), single-activity NavHost |
| Navigation | Navigation Compose, string `Routes` |
| DI | Hilt (`App`, `di/NetworkModule`, `di/AppModule`) |
| Async | Coroutines + Flow + `StateFlow` |
| Network | Retrofit + OkHttp + Gson, `ApiService` via Hilt |
| Session | DataStore (`core/datastore/UserSessionStore`) |
| Persistence | Room (`core/database/ApiCache` + per-feature entities) |
| Image | Coil Compose |

## Layers

```
presentation/   Compose screens, ViewModels (Hilt), NavHost, theme, shared components
  screens/splash, screens/auth, screens/home
  host/ComposeHostActivity  ← launcher entry point
  navigation/Routes, AppNavHost
  components/CommonUi
  theme/Theme + Color + Type + Shape (Theme Builder seed #006A60, dynamic color)
  adaptive/WindowSize (breakpoints) + Previews (form-factor previews)
domain/         Pure Kotlin: model/Auth, repository/AuthRepository, usecase/
data/           repository/AuthRepositoryImpl (DTO → domain mapping lives here)
core/           common/Result + UiText + DispatcherProvider
                network/ApiService + AuthInterceptor + NetworkErrorMapper.safeCall
                datastore/UserSessionStore
                database/AppDatabase + CacheDao + ApiCache (offline cache)
di/             NetworkModule (OkHttp/Retrofit), AppModule (dispatchers, repo binding)
```

Rules: `presentation → domain ← data`; `domain` has zero Android imports.
ViewModels call **use-cases**, never Retrofit. Repositories return `Result<T>`;
errors surface as `UiText`, resolved only in Compose.

Responsive rules (see `skills/jetpack-compose/adaptive/SKILL.md`):

- Every screen reads `LocalWindowWidthClass` (Compact < 600dp, Medium < 840dp,
  else Expanded) and adapts layout — single column on phones, multi-pane or
  side-by-side on larger windows. Constrain content with `contentMaxWidth()`.
- Lists/grids use `GridCells.Adaptive` so column count follows width.
- Keep screens stateless + previewable (Hilt entry wires the ViewModel);
  every screen gets a `@FormFactorPreviews` preview (phone/foldable/tablet).
- Hold state in ViewModels (survives config change); use saveable factories
  (`rememberLazyGridState()`, `rememberScrollState()`) for scroll state.
- Never add `android:configChanges`/`screenOrientation` to the manifest.

## What's wired

- `Splash → SignIn → Home` graph runs end-to-end (stubbed sign-in).
- Session gating via DataStore; auth token auto-attached by `AuthInterceptor`.
- `AuthRepositoryImpl.signIn` is a **placeholder** — declare the real endpoint in
  `ApiService` and map the DTO there (marked `TODO`).

## Adding a feature (repeat per screen)

1. Add endpoint to `core/network/ApiService`.
2. Add domain model + repo function + use-case (validate in use-case).
3. Implement in `data/repository/*`, map DTO → domain. Cache every GET by
   default with `apiCache.getOrFetch("feature-key", ttl) { api.getX() }`
   (stale cache is returned when offline); add a typed entity + DAO in
   `core/database/` only when the list needs querying.
4. Add `XUiState`/`XViewModel` (Hilt) + stateless `@Composable` content with an
   M3 layout, collect with `collectAsStateWithLifecycle()`, one-shot nav via
   `Channel` events. Adapt the layout to `LocalWindowWidthClass` and add a
   `@FormFactorPreviews` preview.
5. Add a `Routes.X` entry + `composable` in `AppNavHost`.

## KMM port (branch `kmm`)

Same ideology, KMP stack: `shared` (commonMain/androidMain/iosMain) +
`androidApp` + `iosApp`. Module mapping:

| Android (`new`) | KMP (`kmm`) |
|---|---|
| Hilt (`@HiltViewModel`, `@Inject`) | Koin (`viewModel { }`, `koinViewModel()`, `initKoinAndroid`/`initKoinIOS`) |
| Retrofit interface + Gson | Ktor client + `ApiService` class + kotlinx.serialization |
| `AuthInterceptor` (OkHttp) | Ktor client plugin (`AuthPlugin`, suspend token read) |
| `HttpException`/`IOException` mapping | `ClientRequestException`/`ServerResponseException`/`kotlinx.io.IOException` |
| Room (`CacheDao`, KSP, `Type`) | SQLDelight (`Cache.sq`, `CacheStore`, `expect fun createDatabase()`) |
| `preferencesDataStore` delegate | `PreferenceDataStoreFactory.createWithPath` + `expect fun sessionDataStorePath()` |
| `Gson.toJson/fromJson` in `ApiCache` | `Json.encodeToString/decodeFromString` with `KSerializer<T>` |
| `Dispatchers.IO` | `expect fun platformIODispatcher()` (IO on Android, Default on iOS) |
| `Build.VERSION` dynamic color | `expect fun rememberDynamicColorScheme()` (null on iOS) |
| string `Routes` | `@Serializable data object` routes, `composable<T>` |
| material-icons | none (letter avatars) |
| `UiText.Resource(@StringRes)` | `UiText.Resource(StringResource)` (compose resources) |

`expect/actual` surface: Ktor engine, DataStore path, database factory,
IO dispatcher, dynamic color — everything else is pure commonMain.

Desktop (macOS) adds a `jvm()` target to `shared` plus a `desktopApp` shell
(`main()` → `initKoinDesktop()` → `Window { App() }`). Desktop actuals: OkHttp
engine, `Dispatchers.IO`, JDBC `JdbcSqliteDriver` (create schema on fresh
file), paths under `~/.app_base/`, no dynamic color; `Dispatchers.Main` comes
from coroutines-swing. `kotlin-jvm` is versionless in the catalog (the Kotlin
plugin is already on the classpath via kotlin-multiplatform).

## Starting a new app from this template

- New repo/branch, replace the trailing `.base` package segment with the new
  app name everywhere: source dirs, `namespace`/`applicationId` in
  `app/build.gradle.kts`, manifest `android:name`s.
- Replace `BuildConfig` `API_URL`/`IMG_BASE_URL`, `app_name`, launcher icons.
- Add the real auth endpoint; delete the demo token stub.
- Optional re-adds: Firebase (BOM + `google-services` plugin + `google-services.json`),
  `lottie-compose` for animated state art.
