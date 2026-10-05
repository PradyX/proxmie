import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';

import '../application/observer_controllers.dart';

/// Continuous monitoring, the honest way: the app only reads the /status of
/// an observer the user runs themselves. It never scans a network, never
/// calls a Proxmie service, and a quiet report is never phrased as "all fine".
class ObserverMonitoringPage extends ConsumerStatefulWidget {
  const ObserverMonitoringPage({super.key});

  @override
  ConsumerState<ObserverMonitoringPage> createState() =>
      _ObserverMonitoringPageState();
}

class _ObserverMonitoringPageState
    extends ConsumerState<ObserverMonitoringPage> {
  final _url = TextEditingController();
  final _token = TextEditingController();
  String? _formError;

  @override
  void dispose() {
    _url.dispose();
    _token.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    final saved = await ref
        .read(observerConfigProvider.notifier)
        .save(url: _url.text, token: _token.text);
    if (!mounted) return;
    if (!saved) {
      setState(
        () => _formError =
            'Use an http:// or https:// address that includes a host, and a '
            'status token of at least 16 characters.',
      );
      return;
    }
    setState(() => _formError = null);
    _token.clear();
    await ref.read(observerStatusProvider.notifier).refresh();
  }

  @override
  Widget build(BuildContext context) {
    final config = ref.watch(observerConfigProvider);
    final status = ref.watch(observerStatusProvider);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const PageHeading(
          title: 'Continuous monitoring.',
          subtitle:
              'Watch backups while this app is closed, using an observer you '
              'run yourself.',
        ),
        CompanionPanel(
          title: 'Observer',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'The observer is a small script you run on your own host. It '
                'watches your Proxmox backup tasks and forwards events to '
                'your own ntfy or Gotify. Nothing leaves your network except '
                'to those addresses you configure, and this app only reads '
                'the observer’s status — it never sends or scans anything.',
              ),
              const SizedBox(height: 16),
              if (config == null) ...[
                TextField(
                  key: const Key('observer-url'),
                  controller: _url,
                  keyboardType: TextInputType.url,
                  decoration: const InputDecoration(
                    labelText: 'Observer address',
                    hintText: 'http://192.168.1.7:8791',
                  ),
                ),
                const SizedBox(height: 12),
                TextField(
                  key: const Key('observer-token'),
                  controller: _token,
                  obscureText: true,
                  decoration: const InputDecoration(
                    labelText: 'Status token',
                    hintText: 'The status.token from the observer config',
                  ),
                ),
                if (_formError != null) ...[
                  const SizedBox(height: 12),
                  Text(
                    _formError!,
                    key: const Key('observer-form-error'),
                    style: TextStyle(
                      color: Theme.of(context).colorScheme.error,
                    ),
                  ),
                ],
                const SizedBox(height: 16),
                FilledButton.icon(
                  onPressed: _save,
                  icon: const Icon(Icons.link),
                  label: const Text('Save and check'),
                ),
              ] else ...[
                Text('Reading ${config.host}'),
                const SizedBox(height: 16),
                Wrap(
                  spacing: 12,
                  runSpacing: 12,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  children: [
                    FilledButton.tonalIcon(
                      onPressed: status.loading
                          ? null
                          : () => ref
                                .read(observerStatusProvider.notifier)
                                .refresh(),
                      icon: const Icon(Icons.refresh),
                      label: const Text('Check now'),
                    ),
                    OutlinedButton.icon(
                      onPressed: () async {
                        await ref.read(observerConfigProvider.notifier).clear();
                      },
                      icon: const Icon(Icons.link_off),
                      label: const Text('Remove from this device'),
                    ),
                  ],
                ),
                const SizedBox(height: 10),
                Text(
                  'Removing only forgets the address and token on this device. '
                  'The observer keeps running until you stop it, and its '
                  'status token stays valid until you change it there.',
                  style: Theme.of(context).textTheme.bodySmall,
                ),
              ],
            ],
          ),
        ),
        const SizedBox(height: 24),
        _StatusPanel(state: status),
      ],
    );
  }
}

class _StatusPanel extends StatelessWidget {
  const _StatusPanel({required this.state});

  final ObserverStatusState state;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final status = state.status;
    return CompanionPanel(
      title: 'Observer status',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (state.loading)
            const Row(
              children: [
                SizedBox(
                  width: 18,
                  height: 18,
                  child: CircularProgressIndicator(strokeWidth: 2),
                ),
                SizedBox(width: 12),
                Text('Reading the observer…'),
              ],
            )
          else if (state.failure != null)
            Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  state.failure!,
                  key: const Key('observer-failure'),
                  style: TextStyle(color: theme.colorScheme.error),
                ),
                const SizedBox(height: 10),
                const Text(
                  'A failed read says nothing about your lab — only that this '
                  'app could not read the observer just now.',
                  style: TextStyle(fontSize: 12),
                ),
              ],
            )
          else if (status == null)
            const Text(
              'No status has been read yet. Once a check succeeds, this panel '
              'shows the observer’s heartbeat, its coverage and the latest '
              'events it forwarded.',
            )
          else ...[
            Wrap(
              spacing: 10,
              runSpacing: 10,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                StatusTag(
                  label: status.healthy
                      ? 'Observer healthy'
                      : 'Observer failing',
                  icon: status.healthy
                      ? Icons.favorite_outline
                      : Icons.error_outline,
                  warning: !status.healthy,
                ),
                if (status.version != null)
                  Text('v${status.version}', style: theme.textTheme.bodySmall),
              ],
            ),
            const SizedBox(height: 12),
            Text(
              'Last successful poll: ${_ago(status.lastSuccessAt)}'
              '${status.consecutiveFailures > 0 ? ' · failing for ${status.consecutiveFailures} consecutive polls' : ''}',
            ),
            if (status.lastError != null) ...[
              const SizedBox(height: 6),
              Text('Last error: ${status.lastError}'),
            ],
            const SizedBox(height: 12),
            Text(
              status.coversEveryNode
                  ? 'Coverage: every visible node was read '
                        '(${status.nodes.length} ${status.nodes.length == 1 ? 'node' : 'nodes'}).'
                  : 'Coverage: ${status.uncoveredNodes.length} of '
                        '${status.nodes.length} nodes could not be read.',
            ),
            if (status.uncoveredNodes.isNotEmpty) ...[
              const SizedBox(height: 6),
              for (final problem in status.uncoveredNodes)
                Text(
                  '· ${problem.node}: ${problem.error}',
                  style: theme.textTheme.bodySmall,
                ),
            ],
            if (status.pendingDeliveries > 0) ...[
              const SizedBox(height: 6),
              Text(
                '${status.pendingDeliveries} notifications could not be '
                'delivered yet and are queued.',
              ),
            ],
            const SizedBox(height: 16),
            Text('Recent events', style: theme.textTheme.labelLarge),
            const SizedBox(height: 6),
            if (status.recentEvents.isEmpty)
              const Text(
                'No events since the observer started watching. A quiet '
                'observer is not proof that nothing happened — it only means '
                'nothing new was seen.',
              )
            else
              for (final event in status.recentEvents.reversed)
                Padding(
                  padding: const EdgeInsets.symmetric(vertical: 2),
                  child: Text(
                    event.at == null
                        ? event.message
                        : '${_clock(event.at!)} · ${event.message}',
                  ),
                ),
          ],
        ],
      ),
    );
  }
}

String _clock(DateTime at) {
  final local = at.toLocal();
  return '${local.hour.toString().padLeft(2, '0')}:'
      '${local.minute.toString().padLeft(2, '0')}';
}

String _ago(DateTime? at) {
  if (at == null) return 'never recorded';
  final delta = DateTime.now().difference(at);
  if (delta.inSeconds < 90) return 'just now';
  if (delta.inMinutes < 60) return '${delta.inMinutes} min ago';
  if (delta.inHours < 24) return '${delta.inHours} h ago';
  return '${delta.inDays} d ago';
}
