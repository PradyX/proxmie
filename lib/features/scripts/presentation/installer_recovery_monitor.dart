import 'package:flutter/widgets.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../connections/application/live_connection_controller.dart';
import '../application/upstream_runs.dart';

/// Once per app launch, return to the latest unreviewed persistent installer
/// belonging to the restored, certificate-verified connection.
class InstallerRecoveryMonitor extends ConsumerStatefulWidget {
  const InstallerRecoveryMonitor({
    super.key,
    required this.router,
    required this.child,
  });
  final GoRouter router;
  final Widget child;

  @override
  ConsumerState<InstallerRecoveryMonitor> createState() =>
      _InstallerRecoveryMonitorState();
}

class _InstallerRecoveryMonitorState
    extends ConsumerState<InstallerRecoveryMonitor> {
  bool _handled = false;

  @override
  Widget build(BuildContext context) {
    final live = ref.watch(liveConnectionProvider);
    final runs = ref.watch(upstreamRunsProvider);
    if (!_handled && live.connected && !live.busy && runs.ready) {
      _handled = true;
      final candidates =
          runs.records
              .where(
                (run) =>
                    !run.reviewed &&
                    run.tmuxVersion == 1 &&
                    run.target.connectionId == live.saved?.id &&
                    run.fingerprint ==
                        live.verification?.certificate.fingerprint &&
                    run.evidence != UpstreamRunEvidence.reserved,
              )
              .toList()
            ..sort((a, b) => b.at.compareTo(a.at));
      if (candidates.isNotEmpty) {
        WidgetsBinding.instance.addPostFrameCallback((_) {
          final path = widget.router.routeInformationProvider.value.uri.path;
          if (mounted &&
              (path == '/' || path == '/home') &&
              ref.read(liveConnectionProvider).verification ==
                  live.verification) {
            widget.router.go('/scripts/${candidates.first.slug}/install');
          }
        });
      }
    }
    return widget.child;
  }
}
