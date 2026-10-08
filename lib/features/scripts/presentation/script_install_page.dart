import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../shared/widgets/companion_widgets.dart';
import '../../connections/application/live_connection_controller.dart';
import '../../connections/domain/live_connection.dart';
import '../../inventory/application/live_inventory_controller.dart';
import '../../inventory/domain/live_inventory.dart';
import '../../provisioning/application/provisioning_controller.dart';
import '../../storage/domain/storage.dart';
import '../application/catalog_controller.dart';
import '../application/installation_controller.dart';
import '../domain/installation.dart';

class ScriptInstallPage extends ConsumerStatefulWidget {
  const ScriptInstallPage({super.key, required this.slug});
  final String slug;
  @override
  ConsumerState<ScriptInstallPage> createState() => _ScriptInstallPageState();
}

class _ScriptInstallPageState extends ConsumerState<ScriptInstallPage> {
  final _form = GlobalKey<FormState>();
  final _id = TextEditingController(), _hostname = TextEditingController();
  final _cpu = TextEditingController(text: '1'),
      _memory = TextEditingController(text: '512');
  final _disk = TextEditingController(text: '2'),
      _vlan = TextEditingController();
  final _ipv4 = TextEditingController(text: 'dhcp'),
      _gateway = TextEditingController();
  String? _node, _template, _storage, _bridge, _failure;
  PreparedInstallation? _review;
  late InstallationController _controller;
  Timer? _poll;
  @override
  void initState() {
    super.initState();
    _hostname.text = widget.slug;
    _controller = ref.read(installationsProvider.notifier);
    // Visible, foreground, read-only reconciliation. Relaunch never submits.
    _poll = Timer.periodic(const Duration(seconds: 8), (_) {
      if (!mounted || !ref.read(liveInventoryProvider).monitoring) return;
      final state = ref.read(installationsProvider),
          owner = ref.read(liveConnectionProvider).saved?.id;
      if (state.busy) return;
      final running = state.records.where(
        (r) =>
            r.connectionId == owner &&
            r.adapterSlug == widget.slug &&
            r.phase == InstallationPhase.running,
      );
      if (running.isNotEmpty) unawaited(_controller.reconcile(running.first));
    });
  }

  @override
  void dispose() {
    _poll?.cancel();
    _controller.clearReview();
    for (final c in [
      _id,
      _hostname,
      _cpu,
      _memory,
      _disk,
      _vlan,
      _ipv4,
      _gateway,
    ]) {
      c.dispose();
    }
    super.dispose();
  }

  void _changed() {
    _controller.clearReview();
    if (_review != null) setState(() => _review = null);
  }

  Widget _field(
    String label,
    TextEditingController controller, {
    bool number = false,
    String? hint,
  }) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: TextFormField(
      key: Key('installer-$label'),
      controller: controller,
      decoration: InputDecoration(labelText: label, helperText: hint),
      keyboardType: number ? TextInputType.number : TextInputType.text,
      onChanged: (_) => _changed(),
      validator: (value) =>
          value == null || value.trim().isEmpty ? 'Enter $label' : null,
    ),
  );
  Widget _choice(
    String label,
    String? selected,
    Map<String, String> values,
    void Function(String?) changed,
  ) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: DropdownButtonFormField<String>(
      key: ValueKey('$label:${values.keys.join(',')}:$selected'),
      initialValue: values.containsKey(selected) ? selected : null,
      isExpanded: true,
      decoration: InputDecoration(labelText: label),
      items: values.entries
          .map(
            (e) => DropdownMenuItem(
              value: e.key,
              child: Text(e.value, overflow: TextOverflow.ellipsis),
            ),
          )
          .toList(),
      onChanged: (value) {
        _changed();
        setState(() => changed(value));
      },
      validator: (value) => value == null ? 'Choose $label' : null,
    ),
  );

  @override
  Widget build(BuildContext context) {
    final entry = ref.watch(scriptCatalogProvider).catalog?.entry(widget.slug);
    final adapter = entry == null ? null : InstallationAdapters.forEntry(entry);
    final live = ref.watch(liveConnectionProvider),
        inventory = ref.watch(liveInventoryProvider);
    final installs = ref.watch(installationsProvider);
    final discoveryState = _node == null
        ? null
        : ref.watch(nodeDiscoveryProvider(_node!));
    final discovery = discoveryState?.discovery;
    final nodes = {
      for (final n in inventory.snapshot?.nodes ?? <LiveNode>[])
        if (n.status == NodeStatus.online) n.name: n.name,
    };
    final templates = <String, String>{
      for (final t in discovery?.templates ?? [])
        if (RegExp(
          r'^debian-13-standard_.*_amd64\.tar\.(?:zst|gz|xz)$',
        ).hasMatch(t.label))
          t.volid: t.label,
    };
    final storages = {
      for (final s in inventory.snapshot?.storages ?? <StorageMount>[])
        if (s.target.node == _node &&
            s.status == StorageStatus.available &&
            s.content.contains('rootdir'))
          s.target.storage: s.target.storage,
    };
    final bridges = {
      for (final bridge in discovery?.bridges ?? <String>[]) bridge: bridge,
    };
    final records = installs.records.where(
      (r) => r.connectionId == live.saved?.id && r.adapterSlug == widget.slug,
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/scripts/${widget.slug}'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('Script details'),
          ),
        ),
        const SizedBox(height: 16),
        Text(
          'Install ${adapter?.name ?? entry?.name ?? widget.slug}',
          style: Theme.of(context).textTheme.headlineMedium,
        ),
        const SizedBox(height: 12),
        const MessagePanel(
          title: 'Installation pilot',
          message:
              'These adapters have source review and automated checks. Live installation and interruption acceptance are still pending. Use a new disposable guest for the pilot.',
        ),
        const SizedBox(height: 20),
        if (!installs.ready)
          MessagePanel(
            title: 'Installation records',
            message: installs.failure?.message ?? 'Loading private records…',
            busy: installs.failure == null,
          ),
        for (final record in records) ...[
          _InstallationCard(record: record, busy: installs.busy),
          const SizedBox(height: 16),
        ],
        if (adapter == null)
          const MessagePanel(
            title: 'Adapter unavailable',
            message:
                'This entry has no available installation adapter. Review its source and compatibility details.',
          )
        else if (!live.connected ||
            live.saved?.authenticationMethod != AuthenticationMethod.password ||
            live.saved?.username != 'root@pam') ...[
          const MessagePanel(
            title: 'Password connection required',
            message:
                'Select a root@pam password connection in Proxmie to use the internal node shell. Passwords stay in device secure storage.',
          ),
          OutlinedButton(
            onPressed: () => context.go('/connections'),
            child: const Text('Choose connection'),
          ),
        ] else ...[
          CompanionPanel(
            title: 'Server and new guest',
            child: Form(
              key: _form,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Text('Server: ${live.saved!.name}'),
                  TextButton(
                    onPressed: installs.busy
                        ? null
                        : () => context.go('/connections'),
                    child: const Text('Change connection'),
                  ),
                  if (!inventory.fresh)
                    OutlinedButton(
                      onPressed: () =>
                          ref.read(liveInventoryProvider.notifier).refresh(),
                      child: const Text('Refresh inventory'),
                    ),
                  _choice('Node', _node, nodes, (v) {
                    _node = v;
                    _template = null;
                    _storage = null;
                    _bridge = null;
                  }),
                  if (discoveryState != null && !discoveryState.ready) ...[
                    Text(
                      discoveryState.failure?.message ??
                          discoveryState.blockedReason ??
                          'Reading templates and bridges…',
                    ),
                    TextButton(
                      onPressed: discoveryState.loading
                          ? null
                          : () => ref
                                .read(nodeDiscoveryProvider(_node!).notifier)
                                .refresh(),
                      child: const Text('Refresh options'),
                    ),
                  ],
                  if (discoveryState?.nextId != null)
                    TextButton(
                      onPressed: installs.busy
                          ? null
                          : () {
                              _changed();
                              _id.text = '${discoveryState!.nextId!.suggested}';
                            },
                      child: Text(
                        'Use suggested ID ${discoveryState!.nextId!.suggested}',
                      ),
                    ),
                  _field(
                    'Guest ID',
                    _id,
                    number: true,
                    hint: 'Must be unused across VMs and containers',
                  ),
                  _field('Hostname', _hostname),
                  _choice(
                    'Debian 13 amd64 template',
                    _template,
                    templates,
                    (v) => _template = v,
                  ),
                  if (_node != null && discovery != null && templates.isEmpty)
                    const Text(
                      'No compatible template is visible. Download a Debian 13 amd64 standard template in Proxmox, then refresh options.',
                    ),
                  _choice(
                    'Disk storage',
                    _storage,
                    storages,
                    (v) => _storage = v,
                  ),
                  _field('CPU cores', _cpu, number: true),
                  _field('Memory (MiB)', _memory, number: true),
                  _field('Disk (GiB)', _disk, number: true),
                  _choice(
                    'Network bridge',
                    _bridge,
                    bridges,
                    (v) => _bridge = v,
                  ),
                  _field('IPv4', _ipv4, hint: 'dhcp or an IPv4 address/prefix'),
                  Padding(
                    padding: const EdgeInsets.only(bottom: 14),
                    child: TextField(
                      controller: _gateway,
                      onChanged: (_) => _changed(),
                      decoration: const InputDecoration(
                        labelText: 'Gateway (static IPv4 only)',
                      ),
                    ),
                  ),
                  Padding(
                    padding: const EdgeInsets.only(bottom: 14),
                    child: TextField(
                      controller: _vlan,
                      keyboardType: TextInputType.number,
                      onChanged: (_) => _changed(),
                      decoration: const InputDecoration(
                        labelText: 'VLAN (optional, 1–4094)',
                      ),
                    ),
                  ),
                  const Text(
                    'Unprivileged · no nesting · stops after installation · on-boot disabled',
                  ),
                  const SizedBox(height: 16),
                  FilledButton.icon(
                    onPressed:
                        installs.busy ||
                            !installs.ready ||
                            !inventory.fresh ||
                            discoveryState?.ready != true
                        ? null
                        : () => _prepare(adapter),
                    icon: installs.busy
                        ? const SizedBox(
                            width: 18,
                            height: 18,
                            child: CircularProgressIndicator(strokeWidth: 2),
                          )
                        : const Icon(Icons.fact_check_outlined),
                    label: const Text('Check and review installation'),
                  ),
                ],
              ),
            ),
          ),
        ],
        if (_failure != null || installs.failure != null) ...[
          const SizedBox(height: 16),
          MessagePanel(
            title: 'Installation needs attention',
            message: _failure ?? installs.failure!.message,
          ),
        ],
        if (_review != null) ...[
          const SizedBox(height: 20),
          CompanionPanel(
            title: 'Review exact installation',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text('Server: ${_review!.serverName}'),
                for (final line in _review!.settings.review(_review!.adapter))
                  Padding(
                    padding: const EdgeInsets.only(top: 12),
                    child: Text(line),
                  ),
                const SizedBox(height: 12),
                Text('Reviewed source: ${InstallationAdapter.sourceRevision}'),
                const SizedBox(height: 16),
                FilledButton.icon(
                  onPressed: installs.busy ? null : _submit,
                  icon: const Icon(Icons.download),
                  label: Text('Install in new LXC ${_review!.settings.vmid}'),
                ),
                TextButton(
                  onPressed: () {
                    _changed();
                  },
                  child: const Text('Edit options'),
                ),
              ],
            ),
          ),
        ],
      ],
    );
  }

  Future<void> _prepare(InstallationAdapter adapter) async {
    if (!_form.currentState!.validate()) return;
    setState(() => _failure = null);
    try {
      final vlan = _vlan.text.trim();
      if (vlan.isNotEmpty && int.tryParse(vlan) == null) {
        throw InstallationSettings.invalid;
      }
      final settings = InstallationSettings(
        node: _node!,
        vmid: int.tryParse(_id.text.trim()) ?? 0,
        hostname: _hostname.text.trim(),
        template: _template!,
        storage: _storage!,
        bridge: _bridge!,
        cores: int.tryParse(_cpu.text) ?? 0,
        memoryMiB: int.tryParse(_memory.text) ?? 0,
        diskGiB: int.tryParse(_disk.text) ?? 0,
        ipv4: _ipv4.text.trim(),
        gateway: _gateway.text.trim(),
        vlan: vlan.isEmpty ? null : int.parse(vlan),
      );
      final review = await _controller.prepare(adapter, settings);
      if (mounted) setState(() => _review = review);
    } catch (error) {
      if (mounted) {
        setState(
          () => _failure = error is ConnectionFailure
              ? error.message
              : InstallationSettings.invalid.message,
        );
      }
    }
  }

  Future<void> _submit() async {
    final review = _review;
    if (review == null) return;
    setState(() {
      _review = null;
      _failure = null;
    });
    try {
      await _controller.submit(review);
    } catch (error) {
      if (mounted) {
        setState(
          () => _failure = error is ConnectionFailure
              ? error.message
              : 'The result is uncertain. Check the installation record before continuing.',
        );
      }
    }
  }
}

class _InstallationCard extends ConsumerWidget {
  const _InstallationCard({required this.record, required this.busy});
  final InstallationRecord record;
  final bool busy;
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final label = switch (record.phase) {
      InstallationPhase.reserved => 'Preparing submission',
      InstallationPhase.running => 'Installation running',
      InstallationPhase.uncertain => 'Outcome uncertain',
      InstallationPhase.failed => 'Installation failed',
      InstallationPhase.reviewed => 'Interruption reviewed',
      InstallationPhase.complete => 'Installation verified',
    };
    return CompanionPanel(
      title: label,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            '${record.settings.node} · LXC ${record.settings.vmid} · ${record.settings.hostname}',
          ),
          Text('Last verified stage: ${record.step}'),
          if (record.phase == InstallationPhase.complete)
            const Padding(
              padding: EdgeInsets.only(top: 8),
              child: Text(
                'The service and HTTP response were verified during installation. The guest finished stopped with on-boot disabled.',
              ),
            ),
          if (record.phase != InstallationPhase.complete)
            const Padding(
              padding: EdgeInsets.only(top: 8),
              child: Text(
                'A partial or running guest may remain. Checking reads the one-run completion record. It never restarts the installer or removes a guest.',
              ),
            ),
          const SizedBox(height: 12),
          OutlinedButton(
            onPressed: busy
                ? null
                : () => ref
                      .read(installationsProvider.notifier)
                      .reconcile(record),
            child: const Text('Check installation'),
          ),
          if (record.phase == InstallationPhase.complete)
            TextButton(
              onPressed: () =>
                  context.go('/guests/container-${record.settings.vmid}'),
              child: const Text('Open guest'),
            ),
          if (record.phase == InstallationPhase.uncertain)
            TextButton(
              onPressed: busy
                  ? null
                  : () async {
                      final approved = await showDialog<bool>(
                        context: context,
                        builder: (context) => AlertDialog(
                          title: Text(
                            'Review LXC ${record.settings.vmid} interruption',
                          ),
                          content: Text(
                            'Check ${record.settings.node} for partial resources and a still-running installer first. Acknowledging keeps LXC ${record.settings.vmid} blocked from retry and allows a different new guest ID. It does not stop, delete, or rerun anything.',
                          ),
                          actions: [
                            TextButton(
                              onPressed: () => Navigator.pop(context, false),
                              child: const Text('Keep unresolved'),
                            ),
                            FilledButton(
                              onPressed: () => Navigator.pop(context, true),
                              child: const Text('I reviewed the node'),
                            ),
                          ],
                        ),
                      );
                      if (approved == true) {
                        await ref
                            .read(installationsProvider.notifier)
                            .acknowledge(record);
                      }
                    },
              child: const Text('Review interruption'),
            ),
        ],
      ),
    );
  }
}
