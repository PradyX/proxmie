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
import '../domain/script_catalog.dart';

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
  Map<String, dynamic>? _targetFacts;
  String? _guest, _governor;
  bool _backupConfirmed = false;
  late InstallationController _controller;
  Timer? _poll;
  @override
  void initState() {
    super.initState();
    _hostname.text = widget.slug;
    if (widget.slug == 'haos-vm') {
      _cpu.text = '2';
      _memory.text = '4096';
      _disk.text = '32';
      _hostname.text = 'homeassistant';
    }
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
    final discoveryState =
        _node == null ||
            (adapter != null &&
                !{
                  ScriptTarget.createLxc,
                  ScriptTarget.createVm,
                }.contains(adapter.target))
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
        MessagePanel(
          title: 'Before you install',
          message:
              adapter?.lifecycleNote ??
              'Check the app requirements and choose where to install it.',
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
          if (adapter.target != ScriptTarget.createLxc)
            _expandedForm(
              adapter,
              live,
              inventory,
              discoveryState,
              installs,
              nodes,
              bridges,
            )
          else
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
                                _id.text =
                                    '${discoveryState!.nextId!.suggested}';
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
                    _field(
                      'IPv4',
                      _ipv4,
                      hint: 'dhcp or an IPv4 address/prefix',
                    ),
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
                  label: Text(switch (_review!.settings.target) {
                    ScriptTarget.createVm =>
                      'Prepare new VM ${_review!.settings.vmid}',
                    ScriptTarget.guestAddon =>
                      'Install Glances in LXC ${_review!.settings.vmid}',
                    ScriptTarget.host =>
                      'Apply governor on ${_review!.settings.node}',
                    _ => 'Install in new LXC ${_review!.settings.vmid}',
                  }),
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

  Widget _expandedForm(
    InstallationAdapter adapter,
    LiveConnectionState live,
    LiveInventoryState inventory,
    NodeDiscoveryState? discovery,
    InstallationState installs,
    Map<String, String> nodes,
    Map<String, String> bridges,
  ) {
    final vm = adapter.target == ScriptTarget.createVm;
    final addon = adapter.target == ScriptTarget.guestAddon;
    final guests = {
      for (final g in inventory.snapshot?.guests ?? <LiveGuest>[])
        if (g.node == _node &&
            g.id > 100 &&
            g.kind.name == 'container' &&
            g.status.name == 'running')
          '${g.id}': 'LXC ${g.id} · ${g.name}',
    };
    final storages = {
      for (final st in inventory.snapshot?.storages ?? <StorageMount>[])
        if (st.target.node == _node &&
            st.status == StorageStatus.available &&
            st.content.contains('images'))
          st.target.storage: st.target.storage,
    };
    return CompanionPanel(
      title: vm
          ? 'Server and new appliance VM'
          : addon
          ? 'Server and existing LXC'
          : 'Node CPU policies',
      child: Form(
        key: _form,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text('Server: ${live.saved!.name}'),
            _choice('Node', _node, nodes, (value) {
              _node = value;
              _storage = null;
              _bridge = null;
              _guest = null;
              _targetFacts = null;
              _governor = null;
              _backupConfirmed = false;
            }),
            if (vm) ...[
              if (discovery?.nextId != null)
                TextButton(
                  onPressed: installs.busy
                      ? null
                      : () {
                          _changed();
                          _id.text = '${discovery!.nextId!.suggested}';
                        },
                  child: Text(
                    'Use suggested ID ${discovery!.nextId!.suggested}',
                  ),
                ),
              _field(
                'Guest ID',
                _id,
                number: true,
                hint: 'Must be unused across VMs and containers',
              ),
              _field('Hostname', _hostname),
              _choice('Disk storage', _storage, storages, (v) => _storage = v),
              _field('CPU cores', _cpu, number: true),
              _field('Memory (MiB)', _memory, number: true),
              _field('Disk (GiB)', _disk, number: true),
              _choice('Network bridge', _bridge, bridges, (v) => _bridge = v),
              TextField(
                controller: _vlan,
                keyboardType: TextInputType.number,
                onChanged: (_) => _changed(),
                decoration: const InputDecoration(
                  labelText: 'VLAN (optional, 1–4094)',
                ),
              ),
              const Text(
                'Pinned HAOS 18.3 image · q35 / OVMF · stays stopped · on-boot disabled. Start separately for first-boot setup.',
              ),
            ] else if (addon) ...[
              _choice('Existing running LXC', _guest, guests, (v) {
                _guest = v;
                _targetFacts = null;
                _backupConfirmed = false;
              }),
              const Text(
                'Debian 13 amd64, unprivileged, no existing Glances. Installs the Debian CLI and local server; no web UI or external listener. LXC 100 is excluded.',
              ),
              CheckboxListTile(
                contentPadding: EdgeInsets.zero,
                value: _backupConfirmed,
                onChanged: (v) {
                  _changed();
                  setState(() => _backupConfirmed = v ?? false);
                },
                title: const Text(
                  'I reviewed this LXC’s backup and recovery before changing it',
                ),
              ),
            ] else ...[
              OutlinedButton(
                onPressed: installs.busy || _node == null
                    ? null
                    : _readPolicies,
                child: const Text('Read CPU policies'),
              ),
              if (_targetFacts != null) ...[
                Text('${_targetFacts!['policyCount']} CPU policies read'),
                Text(
                  'Current governors: ${(_targetFacts!['currentGovernors'] as List).join(', ')}',
                ),
                _choice('Governor', _governor, {
                  for (final v in _targetFacts!['governors'] as List)
                    v as String: v,
                }, (v) => _governor = v),
              ],
              const Text(
                'Changes CPU power/performance immediately on this node. Runtime only; no reboot, service restart or crontab. Previous values are recorded for manual recovery.',
              ),
            ],
            const SizedBox(height: 16),
            FilledButton.icon(
              onPressed:
                  installs.busy ||
                      !installs.ready ||
                      !inventory.fresh ||
                      (vm && discovery?.ready != true) ||
                      (addon && !_backupConfirmed) ||
                      (!vm && !addon && _targetFacts == null)
                  ? null
                  : () => _prepare(adapter),
              icon: const Icon(Icons.fact_check_outlined),
              label: const Text('Check and review installation'),
            ),
          ],
        ),
      ),
    );
  }

  Future<void> _readPolicies() async {
    _changed();
    try {
      final facts = await _controller.inspectTarget(_node!, ScriptTarget.host);
      final governors = facts['governors'];
      final current = facts['currentGovernors'];
      if (governors is! List ||
          governors.isEmpty ||
          !governors.every((v) => InstallationSettings.governors.contains(v)) ||
          current is! List ||
          current.isEmpty ||
          !current.every((v) => InstallationSettings.governors.contains(v)) ||
          facts['policyCount'] is! int ||
          facts['policyCount'] < 1 ||
          facts['policyCount'] > 256) {
        throw InstallationSettings.invalid;
      }
      if (mounted) {
        setState(() {
          _targetFacts = facts;
          _governor = null;
          _failure = null;
        });
      }
    } catch (e) {
      if (mounted) {
        setState(
          () => _failure = e is ConnectionFailure
              ? e.message
              : 'CPU frequency policies are unavailable on this node.',
        );
      }
    }
  }

  Future<InstallationSettings> _expandedSettings(
    InstallationAdapter adapter,
  ) async {
    switch (adapter.target) {
      case ScriptTarget.createVm:
        return InstallationSettings.vm(
          node: _node!,
          vmid: int.tryParse(_id.text) ?? 0,
          hostname: _hostname.text.trim(),
          storage: _storage!,
          bridge: _bridge!,
          cores: int.tryParse(_cpu.text) ?? 0,
          memoryMiB: int.tryParse(_memory.text) ?? 0,
          diskGiB: int.tryParse(_disk.text) ?? 0,
          vlan: _vlan.text.trim().isEmpty ? null : int.tryParse(_vlan.text),
        );
      case ScriptTarget.guestAddon:
        final vmid = int.parse(_guest!);
        final facts = await _controller.inspectTarget(
          _node!,
          ScriptTarget.guestAddon,
          vmid: vmid,
        );
        return InstallationSettings.addon(
          node: _node!,
          vmid: vmid,
          hostname: facts['hostname'] as String,
          targetDigest: facts['digest'] as String,
          backupConfirmed: _backupConfirmed,
        );
      case ScriptTarget.host:
        return InstallationSettings.host(
          node: _node!,
          governor: _governor!,
          targetDigest: _targetFacts!['digest'] as String,
        );
      default:
        throw InstallationSettings.invalid;
    }
  }

  Future<void> _prepare(InstallationAdapter adapter) async {
    if (!_form.currentState!.validate()) return;
    setState(() => _failure = null);
    try {
      final vlan = _vlan.text.trim();
      if (vlan.isNotEmpty && int.tryParse(vlan) == null) {
        throw InstallationSettings.invalid;
      }
      final settings = adapter.target != ScriptTarget.createLxc
          ? await _expandedSettings(adapter)
          : InstallationSettings(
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
      InstallationPhase.complete => switch (record.settings.target) {
        ScriptTarget.createVm => 'Appliance prepared',
        ScriptTarget.guestAddon => 'Addon verified',
        ScriptTarget.host => 'Host setting verified',
        _ => 'Installation verified',
      },
    };
    return CompanionPanel(
      title: label,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(record.settings.targetLabel),
          Text('Last verified stage: ${record.step}'),
          if (record.phase == InstallationPhase.complete)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(record.settings.completedNote),
            ),
          if (record.phase != InstallationPhase.complete)
            const Padding(
              padding: EdgeInsets.only(top: 8),
              child: Text(
                'Partial changes may remain. Checking reads the one-run completion record. It never repeats the operation or removes a guest.',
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
          if (record.phase == InstallationPhase.complete &&
              record.settings.target != ScriptTarget.host)
            TextButton(
              onPressed: () => context.go(
                '/guests/${record.settings.target == ScriptTarget.createVm ? 'vm' : 'container'}-${record.settings.vmid}',
              ),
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
                            'Review ${record.settings.targetLabel} interruption',
                          ),
                          content: Text(
                            'Check ${record.settings.node} for partial changes and a still-running operation first. Acknowledging retains this target’s retry block and allows a different target. It does not stop, delete, or repeat anything.',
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
