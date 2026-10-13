import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_shell.dart';
import 'package:proxmie/features/companion/presentation/guests_page.dart';
import 'package:proxmie/features/companion/presentation/home_page.dart';
import 'package:proxmie/features/companion/presentation/nodes_page.dart';
import 'package:proxmie/features/brief/presentation/service_links_page.dart';
import 'package:proxmie/features/companion/presentation/settings_page.dart';
import 'package:proxmie/features/console/domain/console_session.dart';
import 'package:proxmie/features/console/presentation/console_page.dart';
import 'package:proxmie/features/provisioning/presentation/create_guest_page.dart';
import 'package:proxmie/features/guest_reuse/presentation/clone_guest_page.dart';
import 'package:proxmie/features/scripts/presentation/scripts_page.dart';
import 'package:proxmie/features/scripts/presentation/script_details_page.dart';
import 'package:proxmie/features/scripts/presentation/upstream_install_page.dart';
import 'package:proxmie/features/connections/presentation/connections_page.dart';
import 'package:proxmie/features/connections/presentation/server_setup_page.dart';
import 'package:proxmie/features/journal/presentation/node_journal_page.dart';
import 'package:proxmie/features/monitoring/presentation/observer_monitoring_page.dart';
import 'package:riverpod_annotation/riverpod_annotation.dart';
import 'package:proxmie/features/storage/presentation/backup_jobs_page.dart';
import 'package:proxmie/features/storage/presentation/disk_smart_page.dart';
import 'package:proxmie/features/storage/presentation/storage_page.dart';
import 'package:proxmie/features/operations/presentation/activity_page.dart';
import 'package:proxmie/features/notifications/presentation/notifications_page.dart';
import 'package:proxmie/features/notifications/presentation/notification_preferences_page.dart';

part 'app_router.g.dart';

final appNavigatorKeyProvider = Provider<GlobalKey<NavigatorState>>(
  (ref) => GlobalKey<NavigatorState>(),
);

abstract class AppRoutes {
  static const welcome = '/';
  static const home = '/home';
  static const notifications = '/home/notifications';
  static const services = '/home/services';
  static const guests = '/guests';
  static const nodes = '/nodes';
  static const scripts = '/scripts';
  static const connections = '/connections';
  static const settings = '/settings';
  // Legacy starter links lead back to the companion, without hosted login.
  static const login = '/login';
  static const signUp = '/signup';
  static const forgotPassword = '/forgot-password';
  static const loginOtp = '/login-otp';
}

@riverpod
GoRouter appRouter(Ref ref) {
  final router = GoRouter(
    navigatorKey: ref.read(appNavigatorKeyProvider),
    initialLocation: AppRoutes.welcome,
    routes: [
      GoRoute(
        path: AppRoutes.welcome,
        pageBuilder: (context, state) => NoTransitionPage<void>(
          key: state.pageKey,
          child: const ServerSetupPage(firstRun: true),
        ),
      ),
      for (final path in [
        AppRoutes.login,
        AppRoutes.signUp,
        AppRoutes.forgotPassword,
        AppRoutes.loginOtp,
      ])
        GoRoute(path: path, redirect: (context, state) => AppRoutes.welcome),
      GoRoute(
        path: '/connections/new',
        pageBuilder: (context, state) => NoTransitionPage<void>(
          key: state.pageKey,
          child: const ServerSetupPage(),
        ),
      ),
      GoRoute(
        path: '/connections/edit/:id',
        pageBuilder: (context, state) => NoTransitionPage<void>(
          key: state.pageKey,
          child: ServerSetupPage(profileId: state.pathParameters['id']),
        ),
      ),
      ShellRoute(
        pageBuilder: (context, state, child) => NoTransitionPage<void>(
          key: state.pageKey,
          child: CompanionShell(location: state.uri.path, child: child),
        ),
        routes: [
          GoRoute(
            path: AppRoutes.scripts,
            pageBuilder: (context, state) =>
                _companionPage(state, const ScriptsPage()),
            routes: [
              GoRoute(
                path: 'support',
                redirect: (context, state) => AppRoutes.scripts,
              ),
              GoRoute(
                path: ':slug',
                pageBuilder: (context, state) => _companionPage(
                  state,
                  ScriptDetailsPage(slug: state.pathParameters['slug'] ?? ''),
                ),
                routes: [
                  GoRoute(
                    path: 'install',
                    pageBuilder: (context, state) => _companionPage(
                      state,
                      ScriptInstallFlow(
                        slug: state.pathParameters['slug'] ?? '',
                      ),
                    ),
                  ),
                ],
              ),
            ],
          ),
          GoRoute(
            path: AppRoutes.home,
            pageBuilder: (context, state) =>
                _companionPage(state, const CompanionHomePage()),
            routes: [
              GoRoute(
                path: 'notifications',
                pageBuilder: (context, state) => _companionPage(
                  state,
                  NotificationsPage(
                    showHistory: state.uri.queryParameters['view'] == 'history',
                  ),
                ),
              ),
              GoRoute(
                path: 'services',
                pageBuilder: (context, state) =>
                    _companionPage(state, const ServiceLinksPage()),
              ),
              GoRoute(
                path: 'backups',
                pageBuilder: (context, state) => _companionPage(
                  state,
                  BackupJobsPage(
                    initialGuest: state.uri.queryParameters['guest'],
                  ),
                ),
                routes: [
                  GoRoute(
                    path: ':id',
                    pageBuilder: (context, state) => _companionPage(
                      state,
                      BackupJobPage(id: state.pathParameters['id'] ?? ''),
                    ),
                  ),
                ],
              ),
              GoRoute(
                path: 'storage',
                pageBuilder: (context, state) =>
                    _companionPage(state, const StoragePage()),
                routes: [
                  GoRoute(
                    path: ':node/:storage',
                    pageBuilder: (context, state) => _companionPage(
                      state,
                      StoragePage(
                        node: state.pathParameters['node'],
                        storage: state.pathParameters['storage'],
                      ),
                    ),
                    routes: [
                      GoRoute(
                        path: 'smart',
                        pageBuilder: (context, state) => _companionPage(
                          state,
                          DiskSmartPage(
                            node: state.pathParameters['node'] ?? '',
                            storage: state.pathParameters['storage'] ?? '',
                          ),
                        ),
                      ),
                    ],
                  ),
                ],
              ),
            ],
          ),
          GoRoute(
            path: AppRoutes.guests,
            pageBuilder: (context, state) =>
                _companionPage(state, const GuestsPage()),
            routes: [
              GoRoute(
                path: 'activity',
                pageBuilder: (context, state) =>
                    _companionPage(state, const ActivityPage()),
              ),
              GoRoute(
                path: 'create',
                pageBuilder: (context, state) =>
                    _companionPage(state, const CreateGuestPage()),
              ),
              GoRoute(
                path: 'clone',
                pageBuilder: (context, state) => _companionPage(
                  state,
                  CloneGuestPage(
                    sourceKey: state.uri.queryParameters['source'],
                  ),
                ),
              ),
              GoRoute(
                path: ':id',
                pageBuilder: (context, state) => _companionPage(
                  state,
                  GuestsPage(guestId: state.pathParameters['id']),
                ),
                routes: [
                  for (final mode in ConsoleMode.values)
                    GoRoute(
                      path: mode == ConsoleMode.graphical
                          ? 'graphical'
                          : 'console',
                      pageBuilder: (context, state) => _companionPage(
                        state,
                        ConsolePage(
                          guestRouteId: state.pathParameters['id'] ?? '',
                          mode: mode,
                        ),
                      ),
                    ),
                ],
              ),
            ],
          ),
          GoRoute(
            path: AppRoutes.nodes,
            pageBuilder: (context, state) =>
                _companionPage(state, const NodesPage()),
            routes: [
              GoRoute(
                path: ':id',
                pageBuilder: (context, state) => _companionPage(
                  state,
                  NodesPage(nodeId: state.pathParameters['id']),
                ),
                routes: [
                  GoRoute(
                    path: 'journal',
                    pageBuilder: (context, state) => _companionPage(
                      state,
                      NodeJournalPage(node: state.pathParameters['id'] ?? ''),
                    ),
                  ),
                ],
              ),
            ],
          ),
          GoRoute(
            path: AppRoutes.connections,
            pageBuilder: (context, state) =>
                _companionPage(state, const ConnectionsPage()),
          ),
          GoRoute(
            path: AppRoutes.settings,
            pageBuilder: (context, state) =>
                _companionPage(state, const CompanionSettingsPage()),
            routes: [
              GoRoute(
                path: 'notifications',
                pageBuilder: (context, state) =>
                    _companionPage(state, const NotificationPreferencesPage()),
              ),
              GoRoute(
                path: 'monitoring',
                pageBuilder: (context, state) =>
                    _companionPage(state, const ObserverMonitoringPage()),
              ),
            ],
          ),
        ],
      ),
    ],
  );
  ref.onDispose(router.dispose);
  return router;
}

NoTransitionPage<void> _companionPage(GoRouterState state, Widget child) =>
    NoTransitionPage<void>(
      key: state.pageKey,
      child: CompanionPageBody(scrollKey: state.uri.path, child: child),
    );
