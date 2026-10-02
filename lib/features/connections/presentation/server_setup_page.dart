import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/companion/presentation/connection_status_button.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:proxmie/shared/widgets/proxmie_logo.dart';

class ServerSetupPage extends ConsumerStatefulWidget {
  const ServerSetupPage({super.key, this.profileId, this.firstRun = false});
  final String? profileId;
  final bool firstRun;
  @override
  ConsumerState<ServerSetupPage> createState() => _ServerSetupPageState();
}

class _ServerSetupPageState extends ConsumerState<ServerSetupPage> {
  final _address = TextEditingController();
  final _backup = TextEditingController();
  final _name = TextEditingController(text: 'Home lab');
  final _form = GlobalKey<FormState>();
  int _step = 0;
  ServerAddress? _parsed;
  AddressKind _kind = AddressKind.other;
  bool _addBackup = false;
  bool _changedKind = false;
  bool _missingProfile = false;

  @override
  void initState() {
    super.initState();
    if (widget.profileId != null) {
      final matches = ref
          .read(companionProvider)
          .profiles
          .where((p) => p.id == widget.profileId);
      if (matches.isEmpty) {
        _missingProfile = true;
      } else {
        final profile = matches.first;
        _address.text = profile.primary.url;
        _name.text = profile.name;
        _backup.text = profile.localBackup?.url ?? '';
        _addBackup = profile.localBackup != null;
        _kind = profile.kind;
        _changedKind = true;
      }
    }
  }

  @override
  void dispose() {
    _address.dispose();
    _backup.dispose();
    _name.dispose();
    super.dispose();
  }

  String? _validateAddress(String? input) {
    try {
      ServerAddress.parse(input ?? '');
      return null;
    } on FormatException catch (error) {
      return error.message;
    }
  }

  void _continue() {
    if (!_form.currentState!.validate()) return;
    if (_step == 0) {
      final parsed = ServerAddress.parse(_address.text);
      setState(() {
        _parsed = parsed;
        if (!_changedKind) _kind = parsed.hint;
        _step = 1;
      });
    } else {
      if (_addBackup && ServerAddress.parse(_backup.text).url == _parsed!.url) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text(
              'The backup needs a different address for the same server.',
            ),
          ),
        );
        return;
      }
      setState(() => _step = 2);
    }
  }

  void _save() {
    ref
        .read(companionProvider.notifier)
        .save(
          id: widget.profileId,
          name: _name.text.trim(),
          primary: _parsed!,
          kind: _kind,
          localBackup: _addBackup ? ServerAddress.parse(_backup.text) : null,
        );
    context.go('/home');
  }

  @override
  Widget build(BuildContext context) {
    final wide = MediaQuery.sizeOf(context).width >= 1000;
    final colors = Theme.of(context).colorScheme;
    final editing = widget.profileId != null;
    final form = SafeArea(
      child: Center(
        child: SingleChildScrollView(
          padding: EdgeInsets.all(wide ? 48 : 24),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 480),
            child: _missingProfile
                ? MessagePanel(
                    title: 'This demo profile is no longer here',
                    message: 'Choose a saved server or add a new one.',
                    action: FilledButton(
                      onPressed: () => context.go('/connections'),
                      child: const Text('Back to servers'),
                    ),
                  )
                : Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      const Row(
                        children: [
                          Expanded(
                            child: Align(
                              alignment: Alignment.centerLeft,
                              child: ProxmieLogo(width: 120),
                            ),
                          ),
                          SizedBox(width: 8),
                          ConnectionStatusButton(),
                        ],
                      ),
                      const SizedBox(height: 40),
                      Text(
                        'YOUR HOME LAB, A LITTLE CLOSER',
                        style: Theme.of(context).textTheme.labelMedium
                            ?.copyWith(
                              color: colors.primary,
                              letterSpacing: 1.1,
                            ),
                      ),
                      const SizedBox(height: 14),
                      Text(
                        switch (_step) {
                          0 =>
                            editing
                                ? 'Let’s update your server.'
                                : widget.firstRun
                                ? 'Hey, I’m Proxmie.'
                                : 'Let’s add your server.',
                          1 => 'A second way home?',
                          _ => 'Looking good. Take a look.',
                        },
                        style: Theme.of(context).textTheme.headlineLarge
                            ?.copyWith(
                              fontWeight: FontWeight.w700,
                              letterSpacing: -1.1,
                            ),
                      ),
                      const SizedBox(height: 12),
                      Text(
                        switch (_step) {
                          0 =>
                            'I’ll help you stay close to your home lab. Where can I find your Proxmox server?',
                          1 =>
                            'Let’s choose how you reach this server. You can change my address hint.',
                          _ =>
                            'Here’s your demo setup. We’ll use sample resources so you can explore your companion.',
                        },
                        style: Theme.of(context).textTheme.bodyLarge?.copyWith(
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                      const SizedBox(height: 28),
                      Form(
                        key: _form,
                        child: switch (_step) {
                          0 => _addressStep(),
                          1 => _backupStep(),
                          _ => _reviewStep(),
                        },
                      ),
                      const SizedBox(height: 28),
                      FilledButton.icon(
                        onPressed: _step == 2 ? _save : _continue,
                        icon: Icon(
                          _step == 2
                              ? Icons.arrow_forward_rounded
                              : Icons.arrow_forward,
                        ),
                        label: Text(
                          _step == 2
                              ? editing
                                    ? 'Save demo changes'
                                    : 'Open my demo companion'
                              : 'Continue',
                        ),
                      ),
                      const SizedBox(height: 10),
                      if (_step > 0)
                        TextButton(
                          onPressed: () => setState(() => _step--),
                          child: const Text('Back'),
                        )
                      else if (widget.firstRun)
                        TextButton(
                          onPressed: () {
                            ref.read(companionProvider.notifier).openSample();
                            context.go('/home');
                          },
                          child: const Text('Explore with a sample server'),
                        )
                      else
                        TextButton(
                          onPressed: () => context.go('/connections'),
                          child: const Text('Cancel'),
                        ),
                      const SizedBox(height: 18),
                      Text(
                        'Demo mode · No server requests or credentials.\nYour setup stays in this app session.',
                        textAlign: TextAlign.center,
                        style: Theme.of(context).textTheme.bodySmall?.copyWith(
                          color: colors.onSurfaceVariant,
                        ),
                      ),
                    ],
                  ),
          ),
        ),
      ),
    );
    return Scaffold(
      body: wide
          ? Row(
              children: [
                Expanded(
                  flex: 5,
                  child: Container(
                    color: ProxmieColors.rose,
                    child: SafeArea(
                      child: Center(
                        child: SingleChildScrollView(
                          padding: const EdgeInsets.all(56),
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              const ProxmieLogo(width: 280),
                              const SizedBox(height: 68),
                              const Icon(
                                Icons.cottage_outlined,
                                size: 88,
                                color: ProxmieColors.brandInk,
                              ),
                              const SizedBox(height: 30),
                              Text(
                                'Your lab.\nA familiar place.',
                                style: Theme.of(context).textTheme.displaySmall
                                    ?.copyWith(
                                      color: ProxmieColors.brandInk,
                                      fontWeight: FontWeight.w700,
                                      letterSpacing: -1.5,
                                    ),
                              ),
                              const SizedBox(height: 20),
                              const Text(
                                'A little guidance. A clearer picture.\nAnd another way back when you need it.',
                                style: TextStyle(
                                  color: ProxmieColors.brandInk,
                                  fontSize: 18,
                                  height: 1.6,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
                Expanded(flex: 6, child: form),
              ],
            )
          : form,
    );
  }

  Widget _addressStep() => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      TextFormField(
        controller: _address,
        key: const Key('server-address'),
        decoration: const InputDecoration(
          labelText: 'Proxmox server address',
          hintText: 'https://192.168.1.10:8006',
          helperText:
              'Include a port if your server uses one.\nWithout a scheme, I’ll use https://.',
          helperMaxLines: 3,
        ),
        keyboardType: TextInputType.url,
        autocorrect: false,
        textInputAction: TextInputAction.next,
        validator: _validateAddress,
        onChanged: (_) => _changedKind = false,
        onFieldSubmitted: (_) => _continue(),
      ),
      const SizedBox(height: 22),
      TextFormField(
        controller: _name,
        key: const Key('server-name'),
        decoration: const InputDecoration(
          labelText: 'Server nickname',
          hintText: 'Home lab',
        ),
        textInputAction: TextInputAction.done,
        validator: (value) => (value?.trim().isEmpty ?? true)
            ? 'Give this server a short nickname.'
            : null,
        onFieldSubmitted: (_) => _continue(),
      ),
    ],
  );

  Widget _backupStep() => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      CompanionPanel(
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            const Text('Primary address'),
            const SizedBox(height: 8),
            SelectableText(_parsed!.url, semanticsLabel: _parsed!.url),
            const SizedBox(height: 18),
            DropdownButtonFormField<AddressKind>(
              itemHeight: null,
              initialValue: _kind,
              isExpanded: true,
              decoration: const InputDecoration(labelText: 'Address type'),
              items: AddressKind.values
                  .map(
                    (kind) =>
                        DropdownMenuItem(value: kind, child: Text(kind.label)),
                  )
                  .toList(),
              onChanged: (kind) => setState(() {
                _kind = kind!;
                _changedKind = true;
              }),
            ),
            const SizedBox(height: 12),
            Text(
              'This is an address hint, not a reachability check.',
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ],
        ),
      ),
      const SizedBox(height: 20),
      Text(
        _kind == AddressKind.tailscale
            ? 'This looks like a Tailscale address.'
            : 'Want an optional backup address?',
        style: Theme.of(context).textTheme.titleMedium,
      ),
      const SizedBox(height: 8),
      const Text(
        'Add a local address for this same server. It can help if the primary route is unavailable and you’re on your local network.',
      ),
      const SizedBox(height: 16),
      if (!_addBackup)
        Wrap(
          spacing: 10,
          runSpacing: 8,
          children: [
            OutlinedButton.icon(
              onPressed: () => setState(() => _addBackup = true),
              icon: const Icon(Icons.add),
              label: const Text('Add local address'),
            ),
            TextButton(
              onPressed: () => setState(() => _step = 2),
              child: const Text('Skip for now'),
            ),
          ],
        )
      else ...[
        TextFormField(
          controller: _backup,
          key: const Key('local-backup'),
          decoration: const InputDecoration(
            labelText: 'Local backup address',
            hintText: 'https://192.168.1.10:8006',
            helperText: 'Use the address of the same Proxmox server.',
          ),
          keyboardType: TextInputType.url,
          autocorrect: false,
          textInputAction: TextInputAction.done,
          validator: _validateAddress,
          onFieldSubmitted: (_) => _continue(),
        ),
        const SizedBox(height: 10),
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => setState(() {
              _addBackup = false;
              _backup.clear();
            }),
            icon: const Icon(Icons.remove_circle_outline),
            label: const Text('Remove backup address'),
          ),
        ),
      ],
    ],
  );

  Widget _reviewStep() => CompanionPanel(
    title: _name.text.trim(),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        DetailLine('Primary · ${_kind.label}', _parsed!.url),
        DetailLine(
          'Local backup',
          _addBackup
              ? ServerAddress.parse(_backup.text).url
              : 'Skipped · you can add it later',
        ),
        const Divider(),
        const SizedBox(height: 8),
        const Text(
          'One server, with its primary and optional backup address. No connection has been tested.',
        ),
        const SizedBox(height: 12),
        TextButton.icon(
          onPressed: () => setState(() => _step = 0),
          icon: const Icon(Icons.edit_outlined),
          label: const Text('Edit addresses'),
        ),
      ],
    ),
  );
}
