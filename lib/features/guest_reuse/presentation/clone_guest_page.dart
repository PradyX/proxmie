import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/domain/companion_models.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/guest_management/application/guest_management_controller.dart';
import 'package:proxmie/features/guest_management/domain/guest_configuration.dart';
import 'package:proxmie/features/guest_management/domain/guest_snapshot.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import 'package:proxmie/i18n/strings.g.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/guest_reuse_controller.dart';
import '../domain/guest_clone.dart';
import '../domain/cloud_init_preset.dart';

class CloneGuestPage extends ConsumerStatefulWidget {
  const CloneGuestPage({super.key, this.sourceKey});
  final String? sourceKey;
  @override
  ConsumerState<CloneGuestPage> createState() => _CloneGuestPageState();
}

class _CloneGuestPageState extends ConsumerState<CloneGuestPage> {
  final newId = TextEditingController(), name = TextEditingController();
  LiveGuest? source;
  GuestConfiguration? config;
  List<GuestSnapshot> snapshots = const [];
  bool busy = false, sourceLoading = false, full = true;
  String? node, storage, snapshot, format, presetId, error;
  int generation = 0;
  @override
  void dispose() {
    generation++;
    newId.dispose();
    name.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final s = t.guestReuse;
    final inventory = ref.watch(liveInventoryProvider);
    final profile = ref.watch(companionProvider).activeProfile;
    final reuse = ref.watch(guestReuseProvider);
    ref.listen(companionProvider.select((p) => p.activeProfile?.id), (_, _) {
      setState(() {
        generation++;
        source = null;
        config = null;
        snapshots = [];
        presetId = null;
        node = null;
        storage = null;
        error = null;
        busy = false;
        newId.clear();
        name.clear();
      });
    });
    final guests = inventory.snapshot?.connectionId == profile?.id
        ? inventory.snapshot!.guests.toList()
        : <LiveGuest>[];
    guests.sort(
      (a, b) => a.template != b.template
          ? (a.template ? -1 : 1)
          : a.id.compareTo(b.id),
    );
    final selected = source == null
        ? guests
              .where((g) => '${g.kind.name}-${g.id}' == widget.sourceKey)
              .firstOrNull
        : guests.where((g) => g.key == source!.key).firstOrNull;
    final presets = reuse.data.presets
        .where((p) => p.connectionId == profile?.id)
        .toList();
    final preset = presets.where((p) => p.id == presetId).firstOrNull;
    final nodes =
        inventory.snapshot?.nodes
            .where((n) => n.status == NodeStatus.online)
            .map((n) => n.name)
            .toList() ??
        <String>[];
    final stores =
        inventory.snapshot?.storages
            .where(
              (m) =>
                  m.target.node == node &&
                  m.status == StorageStatus.available &&
                  m.content.contains(
                    selected?.kind == GuestKind.vm ? 'images' : 'rootdir',
                  ),
            )
            .toList() ??
        <StorageMount>[];
    final canPreset =
        config != null &&
        selected != null &&
        CloneInspection.supportsCloudInit(
          GuestTarget.fromGuest(selected),
          config!.config,
          config!.template,
        );
    final available =
        inventory.fresh &&
        selected != null &&
        reuse.ready &&
        !reuse.busy &&
        !busy;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/guests'),
            icon: const Icon(Icons.arrow_back),
            label: Text(s.cancel),
          ),
        ),
        PageHeading(title: s.title, subtitle: s.description),
        CompanionPanel(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (guests.isEmpty || !inventory.fresh) Text(s.empty),
              if (reuse.failure != null) ...[
                Text(reuse.failure!.message),
                TextButton(
                  onPressed: busy
                      ? null
                      : () => ref.read(guestReuseProvider.notifier).restore(),
                  child: Text(t.guestReuse.reload),
                ),
              ],
              _dropdown<String>(
                'clone-source',
                s.source,
                selected?.key,
                guests
                    .map(
                      (g) => DropdownMenuItem(
                        value: g.key,
                        child: Text(
                          '${g.name} · ${g.kind.shortLabel} ${g.id}${g.template ? ' · ${s.template}' : ''}',
                          overflow: TextOverflow.ellipsis,
                        ),
                      ),
                    )
                    .toList(),
                busy
                    ? null
                    : (key) {
                        final guest = guests
                            .where((g) => g.key == key)
                            .firstOrNull;
                        setState(() {
                          source = guest;
                          config = null;
                          snapshots = [];
                          presetId = null;
                          snapshot = null;
                          full = true;
                          node = guest?.node;
                          storage = null;
                          newId.clear();
                          name.clear();
                          error = null;
                        });
                      },
              ),
              if (selected != null) ...[
                const SizedBox(height: 12),
                OutlinedButton.icon(
                  key: const Key('clone-load'),
                  onPressed: available ? () => load(selected) : null,
                  icon: sourceLoading
                      ? const SizedBox.square(
                          dimension: 18,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.refresh),
                  label: Text(s.load),
                ),
              ],
              if (config != null &&
                  selected != null &&
                  source?.key == selected.key) ...[
                const SizedBox(height: 16),
                TextField(
                  key: const Key('clone-new-id'),
                  controller: newId,
                  keyboardType: TextInputType.number,
                  enabled: !busy,
                  decoration: InputDecoration(labelText: s.newId),
                ),
                const SizedBox(height: 12),
                TextField(
                  key: const Key('clone-name'),
                  controller: name,
                  enabled: !busy,
                  decoration: InputDecoration(labelText: s.name),
                ),
                const SizedBox(height: 12),
                _dropdown<String>(
                  'clone-node',
                  s.node,
                  nodes.contains(node) ? node : null,
                  nodes
                      .map((n) => DropdownMenuItem(value: n, child: Text(n)))
                      .toList(),
                  busy
                      ? null
                      : (n) => setState(() {
                          node = n;
                          storage = null;
                        }),
                ),
                const SizedBox(height: 12),
                _dropdown<bool>(
                  'clone-mode',
                  s.mode,
                  full,
                  [
                    DropdownMenuItem(value: true, child: Text(s.full)),
                    if (config!.template)
                      DropdownMenuItem(value: false, child: Text(s.linked)),
                  ],
                  busy
                      ? null
                      : (v) => setState(() {
                          full = v ?? true;
                          if (!full) {
                            storage = null;
                            format = null;
                          }
                        }),
                ),
                if (full) ...[
                  const SizedBox(height: 12),
                  _dropdown<String>(
                    'clone-storage',
                    s.storage,
                    stores.any((m) => m.target.storage == storage)
                        ? storage
                        : null,
                    stores
                        .map(
                          (m) => DropdownMenuItem(
                            value: m.target.storage,
                            child: Text(
                              '${m.target.storage} · ${((m.free ?? 0) / 1073741824).toStringAsFixed(1)} GiB',
                              overflow: TextOverflow.ellipsis,
                            ),
                          ),
                        )
                        .toList(),
                    busy ? null : (v) => setState(() => storage = v),
                  ),
                ] else
                  Text(s.linkedWarning),
                const SizedBox(height: 12),
                _dropdown<String>(
                  'clone-snapshot',
                  s.snapshot,
                  snapshot ?? '',
                  [
                    DropdownMenuItem(value: '', child: Text(s.current)),
                    ...snapshots
                        .where((p) => p.ready)
                        .map(
                          (p) => DropdownMenuItem(
                            value: p.name,
                            child: Text(p.name),
                          ),
                        ),
                  ],
                  busy
                      ? null
                      : (v) => setState(() {
                          snapshot = v == '' ? null : v;
                          presetId = null;
                        }),
                ),
                if (full && selected.kind == GuestKind.vm) ...[
                  const SizedBox(height: 12),
                  _dropdown<String>(
                    'clone-format',
                    s.format,
                    format ?? '',
                    [
                      DropdownMenuItem(value: '', child: Text(s.automatic)),
                      for (final f in ['raw', 'qcow2', 'vmdk'])
                        DropdownMenuItem(value: f, child: Text(f)),
                    ],
                    busy
                        ? null
                        : (v) => setState(() => format = v == '' ? null : v),
                  ),
                  if (format != null) Text(s.formatWarning),
                ],
                if (canPreset) ...[
                  const SizedBox(height: 18),
                  Text(s.presetHelp),
                  const SizedBox(height: 12),
                  _dropdown<String>(
                    'clone-preset',
                    s.preset,
                    preset?.id ?? '',
                    [
                      DropdownMenuItem(value: '', child: Text(s.inherited)),
                      ...presets.map(
                        (p) => DropdownMenuItem(
                          value: p.id,
                          child: Text(p.name, overflow: TextOverflow.ellipsis),
                        ),
                      ),
                    ],
                    busy
                        ? null
                        : (v) => setState(() => presetId = v == '' ? null : v),
                  ),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    children: [
                      TextButton(
                        onPressed: busy ? null : () => editPreset(selected),
                        child: Text(s.newPreset),
                      ),
                      if (preset != null) ...[
                        TextButton(
                          onPressed: busy
                              ? null
                              : () => editPreset(selected, preset),
                          child: Text(s.editPreset),
                        ),
                        TextButton(
                          onPressed: busy
                              ? null
                              : () async {
                                  await ref
                                      .read(guestReuseProvider.notifier)
                                      .deletePreset(preset.id);
                                  if (mounted) setState(() => presetId = null);
                                },
                          child: Text(s.deletePreset),
                        ),
                      ],
                    ],
                  ),
                  if (preset != null) ...[
                    Text('${preset.user} · ${preset.ipv4}'),
                    if (preset.ipv4 != 'dhcp') Text(s.staticWarning),
                  ],
                ],
                const SizedBox(height: 18),
                Text(s.consequence),
                const SizedBox(height: 8),
                Text(s.partial),
                const SizedBox(height: 16),
                FilledButton.icon(
                  key: const Key('clone-review'),
                  onPressed:
                      available &&
                          node != null &&
                          (!full ||
                              stores.any((m) => m.target.storage == storage))
                      ? () => review(selected, preset)
                      : null,
                  icon: const Icon(Icons.copy_all),
                  label: Text(s.review),
                ),
              ],
              if (error != null)
                Padding(
                  padding: const EdgeInsets.only(top: 12),
                  child: Text(error!, key: const Key('clone-error')),
                ),
              TextButton(
                onPressed: () => context.push('/guests/activity'),
                child: Text(s.activity),
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _dropdown<T>(
    String key,
    String label,
    T? value,
    List<DropdownMenuItem<T>> items,
    ValueChanged<T?>? changed,
  ) => DropdownButtonFormField<T>(
    key: ValueKey('$key/$value/${items.length}'),
    initialValue: value,
    isExpanded: true,
    items: items,
    onChanged: changed,
    decoration: InputDecoration(labelText: label),
  );
  Future<void> load(LiveGuest guest) async {
    final ticket = ++generation;
    setState(() {
      busy = true;
      sourceLoading = true;
      error = null;
      source = guest;
      config = null;
      snapshots = [];
      presetId = null;
      snapshot = null;
    });
    try {
      final target = GuestTarget.fromGuest(guest),
          management = ref.read(guestManagementProvider.notifier);
      final current = await management.read(target);
      final id = await ref.read(guestReuseProvider.notifier).suggestId(target);
      List<GuestSnapshot> snaps = const [];
      try {
        snaps = (await management.snapshots(target)).entries;
      } on ConnectionFailure {
        /* Copying current state still remains available. */
      }
      if (!mounted || generation != ticket) return;
      setState(() {
        config = current;
        snapshots = snaps;
        newId.text = '$id';
        name.text =
            '${guest.name.length > 48 ? guest.name.substring(0, 48) : guest.name}-copy';
        node = guest.node;
        full = true;
        format = null;
        storage = null;
      });
    } catch (e) {
      if (mounted && generation == ticket) {
        setState(
          () =>
              error = e is ConnectionFailure ? e.message : t.guestReuse.failed,
        );
      }
    } finally {
      if (mounted && generation == ticket) {
        setState(() {
          busy = false;
          sourceLoading = false;
        });
      }
    }
  }

  Future<void> review(LiveGuest guest, CloudInitPreset? preset) async {
    setState(() {
      busy = true;
      error = null;
    });
    try {
      final request = CloneRequest(
        source: GuestTarget.fromGuest(guest),
        newId: int.tryParse(newId.text.trim()) ?? 0,
        name: name.text.trim(),
        node: node!,
        full: full,
        storage: full ? storage : null,
        snapshot: snapshot,
        format: full ? format : null,
      );
      final ticket = await ref
          .read(guestReuseProvider.notifier)
          .prepare(request, preset: preset);
      if (!mounted) return;
      final s = t.guestReuse;
      final accepted = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          scrollable: true,
          title: Text(s.review),
          content: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                '${s.source}: ${ticket.record.sourceName} · ${guest.kind.shortLabel} ${guest.id} · ${guest.node}${config!.template ? ' · ${s.template}' : ''}',
              ),
              Text(
                '${s.newGuest}: ${request.name} · ${request.newId} · ${request.node}',
              ),
              Text(full ? s.full : s.linked),
              if (request.storage != null)
                Text('${s.storage}: ${request.storage}'),
              Text('${s.snapshot}: ${snapshot ?? s.current}'),
              if (format != null)
                Text('${s.format}: $format. ${s.formatWarning}'),
              Text(
                '${s.cpu}: ${ticket.record.expected['cores'] ?? '—'} · ${s.memory}: ${ticket.record.expected['memory'] ?? '—'}',
              ),
              for (final disk in ticket.record.sizes.entries)
                Text(
                  '${disk.key}: ${(disk.value / 1073741824).toStringAsFixed(2)} GiB',
                ),
              for (final key in ticket.record.expected.keys.where(
                (k) => k.startsWith('net'),
              ))
                Text('$key: ${ticket.record.expected[key]}'),
              if (preset != null) ...[
                const SizedBox(height: 12),
                Text('${s.preset}: ${preset.name}'),
                Text('${s.user}: ${preset.user}'),
                Text('${s.ipv4}: ${preset.ipv4}'),
                if (preset.gateway.isNotEmpty)
                  Text('${s.gateway}: ${preset.gateway}'),
                Text('${s.dns}: ${preset.nameserver}'),
                Text('${s.searchDomain}: ${preset.searchDomain}'),
                SelectableText('${s.keys}:\n${preset.sshKeys}'),
                Text(s.publicOnly),
                if (preset.ipv4 != 'dhcp') Text(s.staticWarning),
              ],
              const SizedBox(height: 12),
              Text(s.consequence),
              Text(s.partial),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: Text(s.cancel),
            ),
            FilledButton(
              key: const Key('confirm-clone'),
              onPressed: () => Navigator.pop(context, true),
              child: Text(s.confirm),
            ),
          ],
        ),
      );
      if (accepted != true || !mounted) return;
      await ref.read(guestReuseProvider.notifier).submit(ticket);
      if (mounted) context.go('/guests/activity');
    } catch (e) {
      if (mounted) {
        setState(
          () =>
              error = e is ConnectionFailure ? e.message : t.guestReuse.failed,
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> editPreset(LiveGuest guest, [CloudInitPreset? old]) async {
    final result = await showDialog<CloudInitPreset>(
      context: context,
      builder: (_) =>
          CloudInitPresetDialog(connectionId: guest.connectionId, preset: old),
    );
    if (result == null || !mounted) return;
    setState(() {
      busy = true;
      error = null;
    });
    try {
      await ref.read(guestReuseProvider.notifier).savePreset(result);
      if (mounted) setState(() => presetId = result.id);
    } catch (e) {
      if (mounted) {
        setState(
          () =>
              error = e is ConnectionFailure ? e.message : t.guestReuse.failed,
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }
}

class CloudInitPresetDialog extends StatefulWidget {
  const CloudInitPresetDialog({
    super.key,
    required this.connectionId,
    this.preset,
  });
  final String connectionId;
  final CloudInitPreset? preset;
  @override
  State<CloudInitPresetDialog> createState() => _CloudInitPresetDialogState();
}

class _CloudInitPresetDialogState extends State<CloudInitPresetDialog> {
  late final fields = {
    for (final key in [
      'name',
      'user',
      'keys',
      'ipv4',
      'gateway',
      'dns',
      'domain',
    ])
      key: TextEditingController(
        text: switch (key) {
          'name' => widget.preset?.name ?? '',
          'user' => widget.preset?.user ?? '',
          'keys' => widget.preset?.sshKeys ?? '',
          'ipv4' => widget.preset?.ipv4 ?? 'dhcp',
          'gateway' => widget.preset?.gateway ?? '',
          'dns' => widget.preset?.nameserver ?? '',
          _ => widget.preset?.searchDomain ?? '',
        },
      ),
  };
  String? error;
  @override
  void dispose() {
    for (final f in fields.values) {
      f.dispose();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final s = t.guestReuse;
    final labels = {
      'name': s.presetName,
      'user': s.user,
      'keys': s.keys,
      'ipv4': s.ipv4,
      'gateway': s.gateway,
      'dns': s.dns,
      'domain': s.searchDomain,
    };
    return AlertDialog(
      scrollable: true,
      title: Text(widget.preset == null ? s.newPreset : s.editPreset),
      content: SizedBox(
        width: 460,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(s.publicOnly),
            for (final e in fields.entries)
              Padding(
                padding: const EdgeInsets.only(top: 14),
                child: TextField(
                  key: ValueKey('preset-${e.key}'),
                  controller: e.value,
                  minLines: e.key == 'keys' ? 3 : 1,
                  maxLines: e.key == 'keys' ? 5 : 1,
                  decoration: InputDecoration(labelText: labels[e.key]),
                ),
              ),
            if (error != null) Text(error!),
          ],
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.pop(context),
          child: Text(s.cancel),
        ),
        FilledButton(
          key: const Key('save-cloud-preset'),
          onPressed: () {
            try {
              final p = CloudInitPreset(
                id:
                    widget.preset?.id ??
                    GuestReuseController.randomId('preset'),
                connectionId: widget.connectionId,
                name: fields['name']!.text.trim(),
                user: fields['user']!.text.trim(),
                sshKeys: fields['keys']!.text.trim(),
                ipv4: fields['ipv4']!.text.trim(),
                gateway: fields['gateway']!.text.trim(),
                nameserver: fields['dns']!.text.trim(),
                searchDomain: fields['domain']!.text.trim(),
              );
              p.configuration;
              Navigator.pop(context, p);
            } catch (e) {
              setState(
                () => error = e is ConnectionFailure ? e.message : s.failed,
              );
            }
          },
          child: Text(s.savePreset),
        ),
      ],
    );
  }
}

class CloneEntryPanel extends StatelessWidget {
  const CloneEntryPanel({super.key, required this.guest, required this.fresh});
  final LiveGuest guest;
  final bool fresh;
  @override
  Widget build(BuildContext context) => CompanionPanel(
    title: t.guestReuse.title,
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(t.guestReuse.description),
        const SizedBox(height: 12),
        OutlinedButton.icon(
          onPressed: fresh && guest.lock == null
              ? () => context.push(
                  '/guests/clone?source=${guest.kind.name}-${guest.id}',
                )
              : null,
          icon: const Icon(Icons.copy_all),
          label: Text(
            guest.template ? t.guestReuse.fromTemplate : t.guestReuse.clone,
          ),
        ),
      ],
    ),
  );
}
