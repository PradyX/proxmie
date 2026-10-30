import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'package:proxmie/features/operations/presentation/guest_actions_panel.dart';
import 'package:proxmie/features/storage/domain/storage.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/provisioning_controller.dart';
import '../data/provisioning_parser.dart';
import '../domain/provisioning.dart';

/// One page, two bounded first wizards. Everything outside the documented
/// field set is excluded on purpose: no privileged containers, no host
/// mounts, no OCI/application containers, no automatic start.
class CreateGuestPage extends ConsumerStatefulWidget {
  const CreateGuestPage({super.key, this.kind = ProvisionKind.lxc});
  final ProvisionKind kind;
  @override
  ConsumerState<CreateGuestPage> createState() => _CreateGuestPageState();
}

class _CreateGuestPageState extends ConsumerState<CreateGuestPage> {
  final _lease = Object();
  // Captured while the widget is alive: a ConsumerState's ref is unusable
  // during dispose, and the lease must still be released.
  late final ProvisioningController _provisioning;
  late ProvisionKind kind = widget.kind;
  final _id = TextEditingController();
  final _name = TextEditingController(text: 'new-guest');
  final _disk = TextEditingController(text: '8');
  final _cores = TextEditingController(text: '1');
  final _memory = TextEditingController(text: '1024');
  final _swap = TextEditingController(text: '512');
  final _cidr = TextEditingController();
  final _gateway = TextEditingController();
  final _dns = TextEditingController();
  final _password = TextEditingController();
  String? node;
  String? template, iso, rootStorage, bridge;
  bool dhcp = true;
  String? message;
  bool busy = false;

  @override
  void initState() {
    super.initState();
    _provisioning = ref.read(provisioningProvider.notifier);
    _provisioning.setVisible(_lease, true);
  }

  @override
  void dispose() {
    _provisioning.setVisible(_lease, false);
    for (final controller in [
      _id,
      _name,
      _disk,
      _cores,
      _memory,
      _swap,
      _cidr,
      _gateway,
      _dns,
      _password,
    ]) {
      controller.dispose();
    }
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final resource = ref.watch(liveInventoryProvider);
    final data = resource.snapshot;
    final provisioning = ref.watch(provisioningProvider);
    final online = data?.nodes
        .where((n) => n.status == NodeStatus.online)
        .map((n) => n.name)
        .toList();
    node ??= _first(online);
    final discovery = node == null
        ? null
        : ref.watch(nodeDiscoveryProvider(node!));
    final mounts = node == null || data == null
        ? const <StorageMount>[]
        : data.storages
              .where(
                (s) =>
                    s.target.node == node &&
                    s.status == StorageStatus.available &&
                    (kind == ProvisionKind.lxc
                        ? MediaRole.isRootDisk(s)
                        : MediaRole.isVmDisk(s)),
              )
              .toList();
    rootStorage ??= mounts.isEmpty ? null : mounts.first.target.storage;
    bridge ??= _first(discovery?.discovery?.bridges);
    final media = kind == ProvisionKind.lxc
        ? discovery?.discovery?.templates ?? const <MediaVolume>[]
        : discovery?.discovery?.isos ?? const <MediaVolume>[];

    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/guests'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('VMs & LXCs'),
          ),
        ),
        PageHeading(
          title: kind == ProvisionKind.lxc
              ? 'A new container, step by step.'
              : 'A new machine, step by step.',
          subtitle:
              'Proxmie reviews exactly what it will send, submits once, and follows the server task separately from the guest being ready.',
        ),
        if (provisioning.failure != null) ...[
          MessagePanel(
            title: 'The creation journal needs attention.',
            message: provisioning.failure!.message,
            action: TextButton(
              onPressed: () =>
                  ref.read(provisioningProvider.notifier).restore(),
              child: const Text('Reload journal'),
            ),
          ),
          const SizedBox(height: 16),
        ],
        for (final record in provisioning.records.where(
          (r) =>
              r.connectionId == ref.watch(companionProvider).activeProfile?.id,
        ))
          ProvisionRecordCard(record: record),
        if (provisioning.records.isNotEmpty) const SizedBox(height: 16),
        if (data == null)
          const MessagePanel(
            title: 'Connect and refresh first.',
            message:
                'Creation needs a current inventory so the node, storage and media you choose are real.',
          )
        else ...[
          CompanionPanel(
            title: 'What should Proxmie create?',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                SegmentedButton<ProvisionKind>(
                  segments: const [
                    ButtonSegment(
                      value: ProvisionKind.lxc,
                      label: Text('LXC container'),
                      icon: Icon(Icons.inventory_2_outlined),
                    ),
                    ButtonSegment(
                      value: ProvisionKind.vm,
                      label: Text('Virtual machine'),
                      icon: Icon(Icons.desktop_windows_outlined),
                    ),
                  ],
                  selected: {kind},
                  onSelectionChanged: (value) => setState(() {
                    kind = value.first;
                    template = null;
                    iso = null;
                    rootStorage = null;
                  }),
                ),
                const SizedBox(height: 14),
                _Picker(
                  label: 'Node',
                  value: node,
                  options: online ?? const [],
                  emptyHint:
                      'No online node is visible. An offline node cannot accept a new guest.',
                  onChanged: (value) => setState(() {
                    node = value;
                    template = null;
                    iso = null;
                    rootStorage = null;
                    bridge = null;
                  }),
                ),
                const SizedBox(height: 20),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        key: const Key('create-vmid'),
                        controller: _id,
                        keyboardType: TextInputType.number,
                        decoration: InputDecoration(
                          labelText: 'VM/LXC ID',
                          helperText: discovery?.nextId?.suggested == null
                              ? 'Read a suggested ID from the server'
                              : 'The server suggested ${discovery!.nextId!.suggested}. This is not a reservation; it is rechecked before creation.',
                        ),
                      ),
                    ),
                    const SizedBox(width: 16),
                    Expanded(
                      child: TextField(
                        key: const Key('create-name'),
                        controller: _name,
                        decoration: const InputDecoration(
                          labelText: 'Hostname / name',
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 20),
                _Picker(
                  label: kind == ProvisionKind.lxc
                      ? 'Template'
                      : 'Installer ISO',
                  value: kind == ProvisionKind.lxc ? template : iso,
                  options: media.map((m) => m.volid).toList(),
                  emptyHint: discovery?.loading == true
                      ? 'Reading this node’s media…'
                      : kind == ProvisionKind.lxc
                      ? 'No Linux template (vztmpl) is visible on this node. Proxmie does not download templates yet.'
                      : 'No ISO is visible on this node. Proxmie does not upload media yet.',
                  onChanged: (value) => setState(() {
                    if (kind == ProvisionKind.lxc) {
                      template = value;
                    } else {
                      iso = value;
                    }
                  }),
                ),
                const SizedBox(height: 20),
                _Picker(
                  label: kind == ProvisionKind.lxc
                      ? 'Root disk storage'
                      : 'Disk storage',
                  value: rootStorage,
                  options: mounts.map((m) => m.target.storage).toList(),
                  emptyHint:
                      'No storage with the ${kind == ProvisionKind.lxc ? 'rootdir' : 'images'} content type is available on this node.',
                  onChanged: (value) => setState(() => rootStorage = value),
                ),
                const SizedBox(height: 20),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        key: const Key('create-disk'),
                        controller: _disk,
                        keyboardType: TextInputType.number,
                        decoration: const InputDecoration(
                          labelText: 'Disk size (GiB)',
                        ),
                      ),
                    ),
                    const SizedBox(width: 16),
                    Expanded(
                      child: TextField(
                        key: const Key('create-cores'),
                        controller: _cores,
                        keyboardType: TextInputType.number,
                        decoration: const InputDecoration(
                          labelText: 'CPU cores',
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 20),
                Row(
                  children: [
                    Expanded(
                      child: TextField(
                        key: const Key('create-memory'),
                        controller: _memory,
                        keyboardType: TextInputType.number,
                        decoration: const InputDecoration(
                          labelText: 'Memory (MiB)',
                        ),
                      ),
                    ),
                    if (kind == ProvisionKind.lxc) ...[
                      const SizedBox(width: 16),
                      Expanded(
                        child: TextField(
                          key: const Key('create-swap'),
                          controller: _swap,
                          keyboardType: TextInputType.number,
                          decoration: const InputDecoration(
                            labelText: 'Swap (MiB)',
                          ),
                        ),
                      ),
                    ],
                  ],
                ),
                const SizedBox(height: 20),
                _Picker(
                  label: 'Network bridge',
                  value: bridge,
                  options: discovery?.discovery?.bridges ?? const [],
                  emptyHint:
                      'No active bridge or vnet is visible on this node. Proxmie never assumes vmbr0.',
                  onChanged: (value) => setState(() => bridge = value),
                ),
                if (kind == ProvisionKind.lxc) ...[
                  const SizedBox(height: 12),
                  SwitchListTile(
                    contentPadding: EdgeInsets.zero,
                    value: dhcp,
                    onChanged: (value) => setState(() => dhcp = value),
                    title: const Text('Ask the network for an address (DHCP)'),
                  ),
                  if (!dhcp) ...[
                    TextField(
                      key: const Key('create-cidr'),
                      controller: _cidr,
                      decoration: const InputDecoration(
                        labelText: 'Static address (CIDR)',
                        hintText: '10.0.0.5/24',
                      ),
                    ),
                    const SizedBox(height: 14),
                    TextField(
                      key: const Key('create-gateway'),
                      controller: _gateway,
                      decoration: const InputDecoration(labelText: 'Gateway'),
                    ),
                  ],
                  const SizedBox(height: 14),
                  TextField(
                    key: const Key('create-dns'),
                    controller: _dns,
                    decoration: const InputDecoration(
                      labelText: 'DNS server (optional)',
                    ),
                  ),
                  const SizedBox(height: 14),
                  TextField(
                    key: const Key('create-password'),
                    controller: _password,
                    obscureText: true,
                    decoration: const InputDecoration(
                      labelText: 'Root password for the guest',
                      helperText:
                          'Kept in memory only for this request and never written to device storage. It is the guest’s own login, separate from your Proxmox sign-in.',
                    ),
                  ),
                ],
                const SizedBox(height: 14),
                const Text(
                  'Proxmie always creates an unprivileged container that stays stopped and does not start at boot. Privileged containers, host mounts, extra disks, passthrough and automatic provisioning scripts are not part of this wizard.',
                ),
              ],
            ),
          ),
          const SizedBox(height: 16),
          if (message != null) ...[
            MessagePanel(title: 'Check these details.', message: message!),
            const SizedBox(height: 16),
          ],
          FilledButton.icon(
            key: const Key('create-review'),
            onPressed: busy || node == null ? null : _review,
            icon: const Icon(Icons.fact_check_outlined),
            label: const Text('Review this creation'),
          ),
        ],
      ],
    );
  }

  Map<String, Object?> _payload() {
    final vmid = int.tryParse(_id.text.trim());
    if (vmid == null) {
      throw const ConnectionFailure(
        ConnectionProblem.response,
        'Enter a numeric VM/LXC ID between 100 and 999999999.',
      );
    }
    return kind == ProvisionKind.lxc
        ? ProvisioningParser.lxcPayload(
            vmid: vmid,
            hostname: _name.text,
            template: template ?? '',
            storage: rootStorage ?? '',
            rootfsGiB: int.tryParse(_disk.text.trim()) ?? 0,
            cores: int.tryParse(_cores.text.trim()) ?? 0,
            memoryMiB: int.tryParse(_memory.text.trim()) ?? 0,
            swapMiB: int.tryParse(_swap.text.trim()) ?? 0,
            bridge: bridge ?? '',
            ipv4: dhcp ? 'ip=dhcp' : 'ip=${_cidr.text.trim()}',
            gateway: dhcp ? null : _gateway.text,
            nameserver: _dns.text,
            rootPassword: _password.text,
          )
        : ProvisioningParser.vmPayload(
            vmid: vmid,
            name: _name.text,
            iso: iso ?? '',
            storage: rootStorage ?? '',
            diskGiB: int.tryParse(_disk.text.trim()) ?? 0,
            cores: int.tryParse(_cores.text.trim()) ?? 0,
            memoryMiB: int.tryParse(_memory.text.trim()) ?? 0,
            bridge: bridge ?? '',
            osType: 'l26',
          );
  }

  List<String> _reviewLines(Map<String, Object?> payload, int vmid) {
    final lines = <String>[
      'Server · ${ref.read(companionProvider).activeProfile?.name ?? 'selected server'}',
      'Node · ${node ?? '—'}',
      '${kind.tenseLabel} ID · $vmid',
      'Name · ${_name.text.trim()}',
      kind == ProvisionKind.lxc
          ? 'Template · ${template ?? '—'}'
          : 'Installer ISO · ${iso ?? '—'}',
      '${kind == ProvisionKind.lxc ? 'Root disk' : 'Disk'} · ${rootStorage ?? '—'}:${_disk.text.trim()} GiB',
      'CPU · ${_cores.text.trim()} core(s)',
      'Memory · ${_memory.text.trim()} MiB',
      if (kind == ProvisionKind.lxc) 'Swap · ${_swap.text.trim()} MiB',
      'Network · ${payload['net0']}',
      if (kind == ProvisionKind.lxc && !dhcp)
        'Static address · ${_cidr.text.trim()}${_gateway.text.trim().isEmpty ? '' : ' via ${_gateway.text.trim()}'}',
      kind == ProvisionKind.lxc
          ? 'Unprivileged · yes (fixed)'
          : 'Firmware · SeaBIOS, disk then ISO boot order',
      'Start after creation · no (fixed)',
      'Start at boot · no (fixed)',
      if (kind == ProvisionKind.lxc && _password.text.isNotEmpty)
        'Root password · set for this request only (not shown, never stored)',
    ];
    return lines;
  }

  Future<void> _review() async {
    setState(() {
      busy = true;
      message = null;
    });
    try {
      final vmid = int.tryParse(_id.text.trim());
      final payload = _payload();
      final selected = kind == ProvisionKind.lxc ? template : iso;
      // The volume id already carries its storage; the fresh discovery read in
      // the controller re-checks that this exact volume is still visible.
      final storage = selected == null ? '' : selected.split(':').first;
      final ticket = await ref
          .read(provisioningProvider.notifier)
          .prepare(
            kind: kind,
            node: node!,
            vmid: vmid!,
            name: _name.text.trim(),
            mediaStorage: storage,
            mediaVolid: selected ?? '',
            payload: payload,
            review: _reviewLines(payload, vmid),
          );
      if (!mounted) return;
      final confirmed = await showDialog<bool>(
        context: context,
        builder: (context) => AlertDialog(
          scrollable: true,
          title: Text('Create ${_name.text.trim()}?'),
          content: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            mainAxisSize: MainAxisSize.min,
            children: [
              for (final line in ticket.review) Text(line),
              const SizedBox(height: 14),
              const Text(
                'Proxmie sends exactly this once. If the response is lost, the creation is recorded as uncertain and never resent; you check it in Proxmox.',
              ),
            ],
          ),
          actions: [
            TextButton(
              onPressed: () => Navigator.pop(context, false),
              child: const Text('Cancel'),
            ),
            FilledButton(
              key: const Key('create-confirm'),
              onPressed: () => Navigator.pop(context, true),
              child: const Text('Create it once'),
            ),
          ],
        ),
      );
      if (confirmed != true || !mounted) return;
      await ref.read(provisioningProvider.notifier).submit(ticket);
    } on ConnectionFailure catch (error) {
      if (mounted) setState(() => message = error.message);
    } catch (_) {
      if (mounted) {
        setState(
          () => message =
              'This creation could not be checked. Refresh the inventory and review it again.',
        );
      }
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }
}

String? _first(List<String>? values) =>
    values == null || values.isEmpty ? null : values.first;

class _Picker extends StatelessWidget {
  const _Picker({
    required this.label,
    required this.value,
    required this.options,
    required this.onChanged,
    required this.emptyHint,
  });
  final String label;
  final String? value;
  final List<String> options;
  final String? emptyHint;
  final ValueChanged<String?> onChanged;
  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      if (options.isEmpty)
        Text('$label · ${emptyHint ?? 'Nothing to choose.'}')
      else
        DropdownButtonFormField<String>(
          key: Key('create-picker-$label'),
          initialValue: options.contains(value) ? value : null,
          isExpanded: true,
          decoration: InputDecoration(labelText: label),
          items: [
            for (final option in options)
              DropdownMenuItem(
                value: option,
                child: Text(option, overflow: TextOverflow.ellipsis),
              ),
          ],
          onChanged: onChanged,
        ),
    ],
  );
}

/// Creation records are kept separate from power actions and are reconciled by
/// reading the server task, never by resending the request.
class ProvisionRecordCard extends ConsumerWidget {
  const ProvisionRecordCard({super.key, required this.record});
  final ProvisionRecord record;
  @override
  Widget build(BuildContext context, WidgetRef ref) => Padding(
    padding: const EdgeInsets.only(bottom: 16),
    child: CompanionPanel(
      title: '${record.kind.tenseLabel} ${record.vmid} · ${record.name}',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('${record.serverName} · ${record.node}'),
          Text(
            'Requested ${record.submittedAt.toLocal().toString().split('.').first}',
          ),
          if (record.checkedAt != null)
            Text(
              'Task checked ${record.checkedAt!.toLocal().toString().split('.').first}',
            ),
          const SizedBox(height: 8),
          StatusTag(
            label: phaseLabel(record.phase),
            icon: Icons.history,
            warning: {
              OperationPhase.failed,
              OperationPhase.rejected,
              OperationPhase.uncertain,
            }.contains(record.phase),
          ),
          if (record.message != null) Text(record.message!),
          if (record.phase == OperationPhase.uncertain)
            Row(
              children: [
                TextButton(
                  onPressed: record.taskId == null
                      ? null
                      : () => ref
                            .read(provisioningProvider.notifier)
                            .check(record.id),
                  child: const Text('Check task status'),
                ),
                TextButton(
                  onPressed: () => ref
                      .read(provisioningProvider.notifier)
                      .resolve(record.id),
                  child: const Text('I reviewed this in Proxmox'),
                ),
              ],
            ),
          if (record.phase == OperationPhase.accepted ||
              record.phase == OperationPhase.running ||
              record.phase == OperationPhase.succeeded)
            TextButton(
              onPressed: () => context.push(
                '/guests/${record.kind == ProvisionKind.vm ? 'vm' : 'container'}-${record.vmid}',
              ),
              child: const Text('Open its details'),
            ),
        ],
      ),
    ),
  );
}
