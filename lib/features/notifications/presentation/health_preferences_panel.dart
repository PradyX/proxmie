import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:flutter/material.dart';
import 'package:proxmie/features/health/domain/health_policy.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';

class HealthPreferencesPanel extends StatelessWidget {
  const HealthPreferencesPanel({
    super.key,
    required this.policy,
    required this.inventory,
    required this.onChanged,
  });
  final HealthPolicy policy;
  final LiveInventory? inventory;
  final ValueChanged<HealthPolicy>? onChanged;
  @override
  Widget build(BuildContext context) {
    Widget choices(
      String title,
      List<int> options,
      int selected,
      String Function(int) label,
      HealthPolicy Function(int) change,
    ) => Padding(
      padding: const EdgeInsets.symmetric(vertical: 10),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(title),
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              for (final n in options)
                ChoiceChip(
                  label: Text(label(n)),
                  selected: selected == n,
                  onSelected: onChanged == null
                      ? null
                      : (_) => onChanged!(change(n)),
                ),
            ],
          ),
        ],
      ),
    );
    final guests = inventory?.guests.where((g) => !g.template).toList() ?? [];
    return CompanionPanel(
      title: 'Backup and health monitoring',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          const Text(
            'Backup tasks and storage availability are observed with visible resource refreshes. Starts and normal successes stay in history by default. Background collection is not available yet. System alerts follow your delivery choice and category/severity rules.',
          ),
          const SizedBox(height: 16),
          _Toggle(
            'Alert on storage pressure',
            policy.storagePressure,
            onChanged == null
                ? null
                : (v) => onChanged!(policy.copyWith(storagePressure: v)),
          ),
          if (policy.storagePressure)
            choices(
              'Storage used',
              [80, 90, 95],
              policy.storagePercent,
              (n) => '$n%',
              (n) => policy.copyWith(storagePercent: n),
            ),
          _Toggle(
            'Alert on CPU and memory pressure',
            policy.resourcePressure,
            onChanged == null
                ? null
                : (v) => onChanged!(policy.copyWith(resourcePressure: v)),
          ),
          if (policy.resourcePressure) ...[
            const Text(
              'Uses available metrics from online nodes and running VMs/LXCs.',
            ),
            choices(
              'CPU used',
              [80, 90, 95],
              policy.cpuPercent,
              (n) => '$n%',
              (n) => policy.copyWith(cpuPercent: n),
            ),
            choices(
              'Memory used',
              [80, 90, 95],
              policy.memoryPercent,
              (n) => '$n%',
              (n) => policy.copyWith(memoryPercent: n),
            ),
          ],
          choices(
            'Consecutive fresh observations',
            [2, 3, 5],
            policy.samples,
            (n) => '$n reads',
            (n) => policy.copyWith(samples: n),
          ),
          choices(
            'Repeat alert cooldown',
            [15, 30, 60],
            policy.cooldownMinutes,
            (n) => '$n min',
            (n) => policy.copyWith(cooldownMinutes: n),
          ),
          const Text(
            'Pressure recovers below 10 percentage points under the threshold. Missing or stale metrics cannot report recovery. Changes during a cooldown remain in history.',
          ),
          const SizedBox(height: 16),
          ExpansionTile(
            tilePadding: EdgeInsets.zero,
            title: const Text('VM/LXC state changes'),
            subtitle: Text('${policy.stateGuests.length} selected'),
            children: [
              const Text(
                'Choose the VMs/LXCs whose running/stopped changes you want to observe. No cause is inferred.',
              ),
              for (final guest in guests)
                _Toggle(
                  '${guest.kind.shortLabel} ${guest.id} · ${guest.name}',
                  policy.stateGuests.contains(guest.routeId),
                  onChanged == null
                      ? null
                      : (v) {
                          final next = {...policy.stateGuests};
                          v
                              ? next.add(guest.routeId)
                              : next.remove(guest.routeId);
                          if (next.length <= 64) {
                            onChanged!(policy.copyWith(stateGuests: next));
                          }
                        },
                ),
              if (guests.isEmpty)
                const Text('Open Home and refresh to select visible VMs/LXCs.'),
            ],
          ),
          ExpansionTile(
            tilePadding: EdgeInsets.zero,
            title: const Text('Backup-age expectations'),
            subtitle: Text('${policy.protectedGuests.length} selected'),
            children: [
              const Text(
                'Select protected VMs/LXCs and an expected interval. Guidance uses successful tasks naming a guest ID. Multi-VM jobs, limited permissions, missing result times or incomplete archives leave coverage unknown. Success does not prove restorability.',
              ),
              choices(
                'Expected successful task interval',
                [1, 3, 7],
                policy.backupAgeDays,
                (n) => '$n ${n == 1 ? 'day' : 'days'}',
                (n) => policy.copyWith(backupAgeDays: n),
              ),
              for (final guest in guests)
                _Toggle(
                  '${guest.kind.shortLabel} ${guest.id} · ${guest.name}',
                  policy.protectedGuests.contains(guest.routeId),
                  onChanged == null
                      ? null
                      : (v) {
                          final next = {...policy.protectedGuests};
                          v
                              ? next.add(guest.routeId)
                              : next.remove(guest.routeId);
                          if (next.length <= 64) {
                            onChanged!(policy.copyWith(protectedGuests: next));
                          }
                        },
                ),
              if (guests.isEmpty)
                const Text('Open Home and refresh to select visible VMs/LXCs.'),
            ],
          ),
          if (policy.stateGuests.isNotEmpty ||
              policy.protectedGuests.isNotEmpty)
            TextButton(
              onPressed: onChanged == null
                  ? null
                  : () => onChanged!(
                      policy.copyWith(stateGuests: {}, protectedGuests: {}),
                    ),
              child: const Text('Clear VM/LXC selections'),
            ),
        ],
      ),
    );
  }
}

class _Toggle extends StatelessWidget {
  const _Toggle(this.label, this.value, this.onChanged);
  final String label;
  final bool value;
  final ValueChanged<bool>? onChanged;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 8),
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          child: Text(label, style: Theme.of(context).textTheme.titleSmall),
        ),
        const SizedBox(width: 12),
        Switch(value: value, onChanged: onChanged),
      ],
    ),
  );
}
