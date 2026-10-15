import 'package:flutter/foundation.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'runtime_platform_stub.dart'
    if (dart.library.io) 'runtime_platform_io.dart'
    as runtime;

/// Each native integration has its own acceptance boundary. A runner or plugin
/// registration alone does not enable a port. Browser builds have no native API.
class PlatformCapabilities {
  const PlatformCapabilities._({
    required this.operatingSystem,
    this.connections = false,
    this.systemAlerts = false,
    this.periodicWorker = false,
    this.whileRunningMonitor = false,
    this.widgets = false,
    this.internalConsoles = false,
  });

  factory PlatformCapabilities.forOperatingSystem(
    String operatingSystem, {
    bool developmentConnections = false,
    bool developmentConsoles = false,
  }) => switch (operatingSystem) {
    'android' => const PlatformCapabilities._(
      operatingSystem: 'android',
      connections: true,
      systemAlerts: true,
      periodicWorker: true,
      widgets: true,
      internalConsoles: true,
    ),
    'macos' => const PlatformCapabilities._(
      operatingSystem: 'macos',
      connections: true,
      systemAlerts: true,
      whileRunningMonitor: true,
      internalConsoles: true,
    ),
    'ios' || 'linux' || 'windows' => PlatformCapabilities._(
      operatingSystem: operatingSystem,
      connections: developmentConnections,
      internalConsoles: developmentConnections && developmentConsoles,
    ),
    _ => PlatformCapabilities._(operatingSystem: operatingSystem),
  };

  /// Linux's verified debug connection path must survive an ordinary Run.
  /// Explicit development flags still override the default, and unaccepted
  /// ports and release/profile builds retain their existing gates.
  factory PlatformCapabilities.forBuild(
    String operatingSystem, {
    required bool debugMode,
    bool? developmentConnections,
    bool developmentConsoles = false,
  }) => PlatformCapabilities.forOperatingSystem(
    operatingSystem,
    developmentConnections:
        debugMode && (developmentConnections ?? operatingSystem == 'linux'),
    developmentConsoles: debugMode && developmentConsoles,
  );

  static PlatformCapabilities get current => PlatformCapabilities.forBuild(
    runtime.operatingSystem,
    debugMode: kDebugMode,
    developmentConnections: const bool.hasEnvironment('PROXMIE_DEV_CONNECTIONS')
        ? const bool.fromEnvironment('PROXMIE_DEV_CONNECTIONS')
        : null,
    developmentConsoles: const bool.fromEnvironment('PROXMIE_DEV_CONSOLES'),
  );

  final String operatingSystem;
  final bool connections;
  final bool systemAlerts;
  final bool periodicWorker;
  final bool whileRunningMonitor;
  final bool widgets;
  final bool internalConsoles;

  bool get backgroundReads => periodicWorker || whileRunningMonitor;
}

final platformCapabilitiesProvider = Provider<PlatformCapabilities>(
  (ref) => PlatformCapabilities.current,
);
