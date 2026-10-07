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

  static PlatformCapabilities get current =>
      PlatformCapabilities.forOperatingSystem(
        runtime.operatingSystem,
        developmentConnections:
            kDebugMode && const bool.fromEnvironment('PROXMIE_DEV_CONNECTIONS'),
        developmentConsoles:
            kDebugMode && const bool.fromEnvironment('PROXMIE_DEV_CONSOLES'),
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
