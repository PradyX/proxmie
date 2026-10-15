import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../../../shared/widgets/companion_widgets.dart';
import '../../../i18n/strings.g.dart';
import '../../companion/domain/companion_models.dart';
import '../application/service_discovery.dart';
import 'service_link_dialog.dart';

class ServiceDiscoverySection extends ConsumerStatefulWidget {
  const ServiceDiscoverySection({super.key});
  @override
  ConsumerState<ServiceDiscoverySection> createState() =>
      _ServiceDiscoverySectionState();
}

class _ServiceDiscoverySectionState
    extends ConsumerState<ServiceDiscoverySection>
    with WidgetsBindingObserver {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState value) {
    if (value == AppLifecycleState.paused ||
        value == AppLifecycleState.hidden ||
        value == AppLifecycleState.detached) {
      ref.read(serviceDiscoveryProvider.notifier).cancel();
    }
  }

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(serviceDiscoveryProvider);
    final controller = ref.read(serviceDiscoveryProvider.notifier);
    return CompanionPanel(
      title: 'Discover guest services',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            'Find web services on your running VMs and LXCs. VMs need a running guest agent to report their IPs. This device must be able to reach the guest network.',
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 12,
            runSpacing: 8,
            children: [
              FilledButton.icon(
                onPressed: state.busy ? null : controller.start,
                icon: const Icon(Icons.radar),
                label: const Text('Discover services'),
              ),
              if (state.busy)
                OutlinedButton(
                  onPressed: controller.cancel,
                  child: const Text('Stop'),
                ),
            ],
          ),
          if (state.busy) ...[
            const SizedBox(height: 12),
            LinearProgressIndicator(
              value: state.total == 0 ? null : state.checked / state.total,
            ),
            const SizedBox(height: 8),
            Text('${state.checked} / ${state.total} checked'),
          ],
          if (state.message != null) ...[
            const SizedBox(height: 12),
            Text(state.message!),
          ],
          for (final result in state.results) ...[
            const SizedBox(height: 12),
            ListTile(
              contentPadding: EdgeInsets.zero,
              title: Text(result.label),
              subtitle: Text(
                '${result.guest.kind.shortLabel} ${result.guest.id} · ${result.guest.name}\n${result.endpoint.uri}\n${result.endpoints.length > 1 ? '${t.serviceDiscovery.otherAddresses(count: result.endpoints.length - 1)}\n' : ''}${result.endpoint.verified ? 'Web endpoint responded; confirm the app name.' : 'TLS could not be verified; check this endpoint before saving.'}',
              ),
              trailing: IconButton(
                tooltip: 'Review service',
                icon: const Icon(Icons.add),
                onPressed: () => showDialog<void>(
                  context: context,
                  builder: (_) => ServiceLinkDialog(discovered: result),
                ),
              ),
            ),
          ],
          if (state.notes.isNotEmpty)
            ExpansionTile(
              tilePadding: EdgeInsets.zero,
              title: Text('Guests needing attention (${state.notes.length})'),
              children: [
                for (final note in state.notes)
                  Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: Align(
                      alignment: Alignment.centerLeft,
                      child: Text(note),
                    ),
                  ),
              ],
            ),
        ],
      ),
    );
  }
}
