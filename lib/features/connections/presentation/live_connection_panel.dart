import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:flutter/material.dart';
import 'package:proxmie/features/operations/application/operation_controller.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/live_connection_controller.dart';
import '../domain/live_connection.dart';
import 'package:proxmie/features/notifications/application/notification_history_controller.dart';
import 'package:proxmie/features/provisioning/application/provisioning_controller.dart';
import 'package:proxmie/features/guest_reuse/application/guest_reuse_controller.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/features/scripts/application/installation_controller.dart';
import 'package:proxmie/features/scripts/application/upstream_runs.dart';

class LiveConnectionPanel extends ConsumerWidget {
  const LiveConnectionPanel({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final live = ref.watch(liveConnectionProvider);
    final controller = ref.read(liveConnectionProvider.notifier);
    final saved = live.saved;
    final verification = live.verification;
    return CompanionPanel(
      title: saved?.name ?? 'Your saved connection',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          // Its own line: at 200% text the chip is wider than a title row can
          // share, and a scale-safe layout beats a clever one.
          Align(
            alignment: Alignment.centerLeft,
            child: StatusTag(
              label: live.label,
              icon: live.connected ? Icons.link : Icons.info_outline,
            ),
          ),
          const SizedBox(height: 14),
          if (live.busy && live.secondFactor == null)
            const LinearProgressIndicator(),
          if (live.failure != null) ...[
            Text(live.failure!.message),
            const SizedBox(height: 12),
          ],
          if (saved != null) ...[
            _DetailGrid(
              facts: [
                (
                  live.connected ? 'Active address' : 'Saved primary',
                  verification?.activeUrl ?? saved.primary.url,
                ),
                (
                  'Authentication',
                  saved.authenticationMethod == AuthenticationMethod.apiToken
                      ? 'API token'
                      : 'Username & password',
                ),
                (
                  saved.authenticationMethod == AuthenticationMethod.apiToken
                      ? 'API token ID'
                      : 'Username',
                  saved.credentialId,
                ),
                if (verification != null && live.connected) ...[
                  ('Proxmox VE version', verification.version),
                  (
                    'Last verified',
                    verification.checkedAt
                        .toLocal()
                        .toString()
                        .split('.')
                        .first,
                  ),
                ],
                if (saved.localBackup != null)
                  ('Local backup', saved.localBackup!.url),
              ],
            ),
            if (verification != null && live.connected) ...[
              Text(
                verification.privilegeCount == 0
                    ? 'Signed in, but no resource privileges were reported. Review permissions in Proxmox.'
                    : 'Your account’s permissions were read successfully. Resource views will respect those permissions.',
              ),
            ],
            const SizedBox(height: 12),
            if (saved.localBackup != null) ...[
              Text(
                saved.backupVerified
                    ? 'Backup certificate matches the primary. It can be tried once on a network failure.'
                    : 'Backup unverified. Automatic fallback is off.',
              ),
            ],
            if (live.backupNote != null) ...[
              const SizedBox(height: 10),
              Text(live.backupNote!),
            ],
            const SizedBox(height: 20),
            Wrap(
              spacing: 10,
              runSpacing: 10,
              children: [
                FilledButton.icon(
                  onPressed: live.busy ? null : controller.reconnect,
                  icon: const Icon(Icons.refresh),
                  label: Text(
                    live.connected ? 'Check connection' : 'Reconnect',
                  ),
                ),
                OutlinedButton.icon(
                  onPressed: live.busy
                      ? null
                      : () => context.go('/connections/edit/${saved.id}'),
                  icon: const Icon(Icons.edit_outlined),
                  label: const Text('Edit connection'),
                ),
                if (saved.localBackup != null && !saved.backupVerified)
                  OutlinedButton(
                    onPressed: live.busy ? null : controller.verifyBackup,
                    child: const Text('Verify local backup'),
                  ),
                if (live.connected)
                  TextButton(
                    onPressed: controller.disconnect,
                    child: const Text('Disconnect'),
                  ),
                TextButton.icon(
                  style: TextButton.styleFrom(
                    foregroundColor: Theme.of(context).colorScheme.error,
                  ),
                  icon: const Icon(Icons.delete_outline),
                  label: const Text('Remove connection'),
                  onPressed: live.busy
                      ? null
                      : () async {
                          final remove = await showDialog<bool>(
                            context: context,
                            builder: (context) => AlertDialog(
                              title: Text('Remove ${saved.name}?'),
                              content: Text(
                                'Remove ${saved.primary.url}, its saved credentials, notification preferences and local notification/operation history from this device? Server tasks can continue after removal. This does not revoke access in Proxmox.',
                              ),
                              actions: [
                                TextButton(
                                  onPressed: () =>
                                      Navigator.pop(context, false),
                                  child: const Text('Keep connection'),
                                ),
                                FilledButton(
                                  onPressed: () => Navigator.pop(context, true),
                                  child: const Text('Remove saved data'),
                                ),
                              ],
                            ),
                          );
                          if (remove == true) {
                            if (!context.mounted) return;
                            final current = ref
                                .read(liveConnectionProvider)
                                .saved;
                            if (current?.id != saved.id ||
                                current?.primary.url != saved.primary.url ||
                                current?.primaryFingerprint !=
                                    saved.primaryFingerprint ||
                                current?.authenticationMethod !=
                                    saved.authenticationMethod ||
                                current?.credentialId != saved.credentialId) {
                              return;
                            }
                            await controller.disconnect();
                            final historyForgotten = await ref
                                .read(notificationHistoryProvider.notifier)
                                .forgetConnection(saved.id);
                            if (!historyForgotten) {
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  const SnackBar(
                                    content: Text(
                                      'Notification history could not be removed. Check device secure-storage access, then retry removing the connection.',
                                    ),
                                  ),
                                );
                              }
                              return;
                            }
                            final forgotten = await ref
                                .read(operationsProvider.notifier)
                                .forgetConnection(saved.id);
                            if (!forgotten) {
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  const SnackBar(
                                    content: Text(
                                      'The operation journal could not be removed. Check device secure-storage access, then retry removing the connection.',
                                    ),
                                  ),
                                );
                              }
                              return;
                            }
                            // The provisioning journal is a separate store and is
                            // verified before the profile itself is deleted.
                            final managementForgotten = await ref
                                .read(guestManagementProvider.notifier)
                                .forgetConnection(saved.id);
                            if (!managementForgotten) {
                              return;
                            }
                            final reuseForgotten = await ref
                                .read(guestReuseProvider.notifier)
                                .forgetConnection(saved.id);
                            if (!reuseForgotten) {
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  SnackBar(
                                    content: Text(
                                      ref
                                              .read(guestReuseProvider)
                                              .failure
                                              ?.message ??
                                          t.guestReuse.removalWait,
                                    ),
                                  ),
                                );
                              }
                              return;
                            }
                            final provisioningForgotten = await ref
                                .read(provisioningProvider.notifier)
                                .forgetConnection(saved.id);
                            if (provisioningForgotten) {
                              final installationsForgotten = await ref
                                  .read(installationsProvider.notifier)
                                  .forgetConnection(saved.id);
                              if (installationsForgotten) {
                                await ref
                                    .read(upstreamRunsProvider.notifier)
                                    .load();
                                final upstreamForgotten = await ref
                                    .read(upstreamRunsProvider.notifier)
                                    .forgetConnection(saved.id);
                                if (upstreamForgotten) {
                                  await controller.remove();
                                } else if (context.mounted) {
                                  ScaffoldMessenger.of(context).showSnackBar(
                                    const SnackBar(
                                      content: Text(
                                        'Script attempt records could not be removed. Check secure-storage access and retry.',
                                      ),
                                    ),
                                  );
                                }
                              } else if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  const SnackBar(
                                    content: Text(
                                      'Installation records could not be removed. Wait for the current check or restore secure-storage access, then retry.',
                                    ),
                                  ),
                                );
                              }
                            } else if (context.mounted) {
                              ScaffoldMessenger.of(context).showSnackBar(
                                const SnackBar(
                                  content: Text(
                                    'The creation journal could not be removed. Check device secure-storage access, then retry removing the connection.',
                                  ),
                                ),
                              );
                            }
                          }
                        },
                ),
              ],
            ),
          ] else if (live.failure != null)
            OutlinedButton(
              onPressed: controller.restore,
              child: const Text('Retry loading saved connection'),
            ),
          const SizedBox(height: 18),
          const Text(
            'Home, VMs & LXCs and Nodes show read-only server data. Resources outside your sign-in’s permissions are omitted by Proxmox.',
          ),
        ],
      ),
    );
  }
}

/// Connection facts read as one column while the card is narrow and as two
/// columns once there is width to spare. The second column hugs the card's
/// right edge, so a desktop card doesn't run a thin strip down the left with
/// an empty right half.
class _DetailGrid extends StatelessWidget {
  const _DetailGrid({required this.facts});

  final List<(String, String)> facts;

  @override
  Widget build(BuildContext context) => LayoutBuilder(
    builder: (context, box) {
      if (box.maxWidth < 620) {
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            for (final (label, value) in facts) DetailLine(label, value),
          ],
        );
      }
      const gap = 32.0;
      final width = (box.maxWidth - gap) / 2;
      return Wrap(
        spacing: gap,
        children: [
          for (final (index, (label, value)) in facts.indexed)
            SizedBox(
              width: width,
              child: DetailLine(
                label,
                value,
                align: index.isOdd ? TextAlign.end : TextAlign.start,
              ),
            ),
        ],
      );
    },
  );
}
