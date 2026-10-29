import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:proxmie/shared/widgets/home_canvas_section.dart';
import 'package:proxmie/i18n/strings.g.dart';

import '../application/maintenance_controller.dart';
import '../domain/maintenance_window.dart';

/// Opens the same add-window dialog Home's compact maintenance tile uses.
Future<void> showAddMaintenanceWindow(BuildContext context) => showDialog<void>(
  context: context,
  builder: (_) => const _AddWindowDialog(),
);

/// Maintenance windows on Home. Everything here is user-authored and lives on
/// this device; an expired window is never hidden — it says it expired.
class MaintenancePanel extends ConsumerWidget {
  const MaintenancePanel({super.key, this.compact = false});
  final bool compact;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final windows = ref.watch(maintenanceProvider);
    final now = DateTime.now();
    final child = Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (windows.isEmpty && compact)
          Text(
            t.serviceCanvas.noMaintenanceWindow,
            style: Theme.of(context).textTheme.bodyMedium?.copyWith(
              color: Theme.of(context).colorScheme.onSurfaceVariant,
            ),
          )
        else if (windows.isEmpty)
          const Text(
            'No maintenance window is planned or running. A window carries '
            'its own expiry and a small recovery checklist, and lives on '
            'this device, for this connection only.',
          ),
        for (final window in windows) ...[
          _WindowRow(window: window, now: now),
          const SizedBox(height: 8),
        ],
        const SizedBox(height: 8),
        OutlinedButton.icon(
          onPressed: () => showDialog<void>(
            context: context,
            builder: (_) => const _AddWindowDialog(),
          ),
          icon: const Icon(Icons.build_outlined),
          label: Text(
            windows.isEmpty
                ? compact
                      ? t.serviceCanvas.planMaintenance
                      : 'Plan a maintenance window'
                : 'Add another',
          ),
        ),
      ],
    );
    return compact
        ? HomeCanvasSection(title: t.serviceCanvas.maintenance, child: child)
        : CompanionPanel(title: 'Maintenance', child: child);
  }
}

class _WindowRow extends ConsumerWidget {
  const _WindowRow({required this.window, required this.now});

  final MaintenanceWindow window;
  final DateTime now;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final theme = Theme.of(context);
    final status = window.statusAt(now);
    final (label, icon, warning) = switch (status) {
      MaintenanceStatus.active => (
        'Active now',
        Icons.play_circle_outline,
        false,
      ),
      MaintenanceStatus.scheduled => ('Scheduled', Icons.schedule, false),
      MaintenanceStatus.expired => ('Expired', Icons.history_toggle_off, true),
    };
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            crossAxisAlignment: CrossAxisAlignment.center,
            children: [
              Expanded(
                child: Text(window.title, style: theme.textTheme.titleSmall),
              ),
              StatusTag(label: label, icon: icon, warning: warning),
              IconButton(
                tooltip: 'Remove ${window.title}',
                padding: EdgeInsets.zero,
                constraints: const BoxConstraints.tightFor(
                  width: 40,
                  height: 40,
                ),
                iconSize: 18,
                icon: const Icon(Icons.close),
                onPressed: () =>
                    ref.read(maintenanceProvider.notifier).remove(window.id),
              ),
            ],
          ),
          Text(
            _describeExpiry(window, now),
            style: theme.textTheme.bodySmall?.copyWith(
              color: status == MaintenanceStatus.expired
                  ? theme.colorScheme.error
                  : theme.colorScheme.onSurfaceVariant,
            ),
          ),
          if (window.note != null) ...[
            const SizedBox(height: 6),
            Text(window.note!),
          ],
          if (window.steps.isNotEmpty) ...[
            const SizedBox(height: 10),
            Text(
              'Recovery checklist · ${window.doneSteps} of '
              '${window.steps.length} done',
              style: theme.textTheme.labelLarge,
            ),
            for (final step in window.steps)
              InkWell(
                key: ValueKey('maintenance-step/${window.id}/${step.id}'),
                onTap: () => ref
                    .read(maintenanceProvider.notifier)
                    .toggleStep(window.id, step.id),
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.center,
                  children: [
                    IgnorePointer(
                      child: Checkbox(
                        value: step.done,
                        visualDensity: VisualDensity.compact,
                        materialTapTargetSize: MaterialTapTargetSize.shrinkWrap,
                        onChanged: (_) {},
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        step.text,
                        style: step.done
                            ? theme.textTheme.bodyMedium?.copyWith(
                                decoration: TextDecoration.lineThrough,
                                color: theme.colorScheme.onSurfaceVariant,
                              )
                            : theme.textTheme.bodyMedium,
                      ),
                    ),
                  ],
                ),
              ),
          ],
        ],
      ),
    );
  }
}

String _describeExpiry(MaintenanceWindow window, DateTime now) {
  final remaining = window.expiresAt.difference(now);
  String span(Duration duration) {
    final days = duration.inDays;
    final hours = duration.inHours % 24;
    final minutes = duration.inMinutes % 60;
    if (days > 0) return '$days d $hours h';
    if (hours > 0) return '$hours h $minutes min';
    return '$minutes min';
  }

  final clock =
      '${window.expiresAt.hour.toString().padLeft(2, '0')}:'
      '${window.expiresAt.minute.toString().padLeft(2, '0')}';
  if (remaining.isNegative) {
    return 'Expired ${span(remaining.abs())} ago (was due $clock)';
  }
  return 'Expires in ${span(remaining)} (at $clock)';
}

enum _ExpiryPreset {
  h1('In 1 hour', Duration(hours: 1)),
  h4('In 4 hours', Duration(hours: 4)),
  h12('In 12 hours', Duration(hours: 12)),
  d1('In 1 day', Duration(days: 1)),
  d3('In 3 days', Duration(days: 3));

  const _ExpiryPreset(this.label, this.duration);

  final String label;
  final Duration duration;
}

class _AddWindowDialog extends ConsumerStatefulWidget {
  const _AddWindowDialog();

  @override
  ConsumerState<_AddWindowDialog> createState() => _AddWindowDialogState();
}

class _AddWindowDialogState extends ConsumerState<_AddWindowDialog> {
  final _title = TextEditingController();
  final _note = TextEditingController();
  final _steps = TextEditingController();
  _ExpiryPreset _preset = _ExpiryPreset.h4;
  String? _error;

  @override
  void dispose() {
    _title.dispose();
    _note.dispose();
    _steps.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    final saved = await ref
        .read(maintenanceProvider.notifier)
        .add(
          title: _title.text,
          note: _note.text.trim().isEmpty ? null : _note.text,
          expiresAt: DateTime.now().add(_preset.duration),
          steps: _steps.text.split('\n').toList(),
        );
    if (!mounted) return;
    if (!saved) {
      setState(
        () => _error =
            'A window needs a name (80 characters or less), a note under 400 '
            'characters and at most 10 steps of 120 characters each.',
      );
      return;
    }
    Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      title: const Text('Plan a maintenance window'),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            TextField(
              key: const Key('maintenance-title'),
              controller: _title,
              autofocus: true,
              decoration: const InputDecoration(
                labelText: 'What is this window for?',
                hintText: 'Upgrade pve1 and reboot',
              ),
            ),
            const SizedBox(height: 12),
            TextField(
              key: const Key('maintenance-note'),
              controller: _note,
              maxLines: 2,
              decoration: const InputDecoration(
                labelText: 'Note (optional)',
                hintText: 'Anything to remember while it runs',
              ),
            ),
            const SizedBox(height: 12),
            Text('Expires', style: Theme.of(context).textTheme.labelLarge),
            const SizedBox(height: 6),
            Wrap(
              spacing: 8,
              runSpacing: 8,
              children: [
                for (final preset in _ExpiryPreset.values)
                  ChoiceChip(
                    key: Key('maintenance-expiry-${preset.name}'),
                    label: Text(preset.label),
                    selected: _preset == preset,
                    onSelected: (_) => setState(() => _preset = preset),
                  ),
              ],
            ),
            const SizedBox(height: 12),
            TextField(
              key: const Key('maintenance-steps'),
              controller: _steps,
              maxLines: 3,
              keyboardType: TextInputType.multiline,
              decoration: const InputDecoration(
                labelText: 'Recovery checklist (optional)',
                hintText: 'One step per line\ne.g. Confirm backups ran',
              ),
            ),
            if (_error != null) ...[
              const SizedBox(height: 12),
              Text(
                _error!,
                key: const Key('maintenance-error'),
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
            ],
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Cancel'),
        ),
        FilledButton(onPressed: _submit, child: const Text('Start tracking')),
      ],
    );
  }
}
