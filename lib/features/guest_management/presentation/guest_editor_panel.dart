import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/guest_management_controller.dart';
import '../domain/guest_configuration.dart';
import 'guest_change_widgets.dart';

class GuestEditorPanel extends ConsumerStatefulWidget {
  const GuestEditorPanel({super.key, required this.guest, required this.fresh});
  final LiveGuest guest;
  final bool fresh;
  @override
  ConsumerState<GuestEditorPanel> createState() => _GuestEditorPanelState();
}

class _GuestEditorPanelState extends ConsumerState<GuestEditorPanel> {
  final fields = {
    for (final k in ['name', 'cores', 'memory', 'tags', 'startup', 'size'])
      k: TextEditingController(),
  };
  GuestConfiguration? config;
  bool busy = false, onboot = false;
  String? disk, error;
  @override
  void dispose() {
    for (final c in fields.values) {
      c.dispose();
    }
    super.dispose();
  }

  Future<void> load() async {
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final value = await ref
          .read(guestManagementProvider.notifier)
          .read(GuestTarget.fromGuest(widget.guest));
      if (!mounted) return;
      setState(() {
        config = value;
        for (final key in ['name', 'cores', 'memory', 'tags', 'startup']) {
          fields[key]!.text =
              (value.config[key == 'name' ? value.nameKey : key] ?? '')
                  .toString();
        }
        onboot = value.config['onboot'] == 1;
        disk = value.disks.keys.firstOrNull;
      });
    } catch (e) {
      if (mounted) {
        setState(
          () => error = e is ConnectionFailure
              ? e.message
              : t.guestManagement.failed,
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> save(GuestChangeKind kind) async {
    final current = config;
    if (current == null) return;
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final desired = kind == GuestChangeKind.edit
          ? {
              current.nameKey: fields['name']!.text.trim(),
              if (fields['cores']!.text.trim().isNotEmpty)
                'cores': int.tryParse(fields['cores']!.text),
              if (fields['memory']!.text.trim().isNotEmpty)
                'memory': int.tryParse(fields['memory']!.text),
              'tags': fields['tags']!.text.trim(),
              if (fields['startup']!.text.trim().isNotEmpty)
                'startup': fields['startup']!.text.trim(),
              'onboot': onboot ? 1 : 0,
            }
          : {'disk': disk, 'size': '${fields['size']!.text.trim()}G'};
      final ticket = await ref
          .read(guestManagementProvider.notifier)
          .prepare(current.target, kind, desired);
      if (!mounted) return;
      if (await reviewGuestChange(
        context,
        ticket,
        consequence: kind == GuestChangeKind.grow
            ? t.guestManagement.growthWarning
            : null,
      )) {
        await ref.read(guestManagementProvider.notifier).submit(ticket);
      }
    } catch (e) {
      if (mounted) {
        setState(
          () => error = e is ConnectionFailure
              ? e.message
              : t.guestManagement.failed,
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(guestManagementProvider);
    final c = config;
    final available =
        widget.fresh &&
        !busy &&
        !state.busy &&
        state.ready &&
        !widget.guest.template &&
        widget.guest.lock == null;
    return CompanionPanel(
      title: t.guestManagement.title,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          OutlinedButton.icon(
            key: const Key('guest-edit-load'),
            onPressed: available ? load : null,
            icon: const Icon(Icons.edit_outlined),
            label: Text(
              c == null ? t.guestManagement.load : t.guestManagement.refresh,
            ),
          ),
          if (busy) const LinearProgressIndicator(),
          if (error != null) Text(error!),
          if (c != null) ...[
            if (c.pending.isNotEmpty)
              Text(
                t.guestManagement.pending(
                  fields: c.pending.keys.map(fieldLabel).join(', '),
                ),
              ),
            for (final k in ['name', 'cores', 'memory', 'tags', 'startup'])
              Padding(
                padding: const EdgeInsets.only(top: 12),
                child: TextField(
                  key: Key('guest-edit-$k'),
                  controller: fields[k],
                  enabled: available,
                  keyboardType: {'cores', 'memory'}.contains(k)
                      ? TextInputType.number
                      : TextInputType.text,
                  decoration: InputDecoration(labelText: fieldLabel(k)),
                ),
              ),
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: Text(t.guestManagement.onboot),
              value: onboot,
              onChanged: available ? (v) => setState(() => onboot = v) : null,
            ),
            FilledButton(
              onPressed: available ? () => save(GuestChangeKind.edit) : null,
              child: Text(t.guestManagement.save),
            ),
            if (c.disks.isNotEmpty) ...[
              const Divider(height: 32),
              Text(t.guestManagement.growthWarning),
              DropdownButtonFormField<String>(
                initialValue: disk,
                decoration: InputDecoration(labelText: t.guestManagement.disk),
                items: c.disks.entries
                    .map(
                      (e) => DropdownMenuItem(
                        value: e.key,
                        child: Text(
                          '${e.key} · ${(e.value / 1073741824).toStringAsFixed(1)} GiB',
                        ),
                      ),
                    )
                    .toList(),
                onChanged: available ? (v) => setState(() => disk = v) : null,
              ),
              TextField(
                key: const Key('guest-grow-size'),
                controller: fields['size'],
                enabled: available,
                keyboardType: TextInputType.number,
                decoration: InputDecoration(labelText: t.guestManagement.size),
              ),
              OutlinedButton(
                onPressed: available ? () => save(GuestChangeKind.grow) : null,
                child: Text(t.guestManagement.grow),
              ),
            ],
          ],
          GuestChangeRecords(target: GuestTarget.fromGuest(widget.guest)),
        ],
      ),
    );
  }
}
