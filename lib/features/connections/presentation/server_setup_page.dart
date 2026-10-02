import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:proxmie/core/theme/theme.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/companion/presentation/connection_status_button.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import 'package:proxmie/shared/widgets/proxmie_logo.dart';
import '../application/live_connection_controller.dart';
import '../domain/live_connection.dart';
import 'api_connection_help_dialog.dart';

class ServerSetupPage extends ConsumerStatefulWidget {
  const ServerSetupPage({
    super.key,
    this.profileId,
    this.firstRun = false,
    this.demoMode = false,
  });
  final String? profileId;
  final bool firstRun;
  final bool demoMode;
  @override
  ConsumerState<ServerSetupPage> createState() => _ServerSetupPageState();
}

class _ServerSetupPageState extends ConsumerState<ServerSetupPage> {
  final _address = TextEditingController();
  final _backup = TextEditingController();
  final _name = TextEditingController(text: 'Home lab');
  final _form = GlobalKey<FormState>();
  final _tokenId = TextEditingController();
  final _secret = TextEditingController();
  String? _approvedFingerprint;
  String? _approvedOrigin;
  bool get _demo =>
      widget.demoMode || widget.profileId?.startsWith('demo-') == true;
  int get _finalStep => _demo ? 2 : 3;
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
        if (!profile.isDemo) {
          _tokenId.text = ref.read(liveConnectionProvider).saved?.tokenId ?? '';
        }
      }
    }
  }

  @override
  void dispose() {
    _address.dispose();
    _backup.dispose();
    _name.dispose();
    _tokenId.dispose();
    _secret.dispose();
    super.dispose();
  }

  String? _validateAddress(String? input) {
    try {
      final address = ServerAddress.parse(input ?? '');
      if (!_demo && address.uri.scheme != 'https') {
        return 'Use HTTPS for real credentials.';
      }
      return null;
    } on FormatException catch (error) {
      return error.message;
    }
  }

  void _continue() {
    if (!_form.currentState!.validate()) return;
    FocusScope.of(context).unfocus();
    if (_step == 0) {
      final parsed = ServerAddress.parse(_address.text);
      if (_approvedOrigin != parsed.url) _approvedFingerprint = null;
      setState(() {
        _parsed = parsed;
        if (!_changedKind) _kind = parsed.hint;
        _step = 1;
      });
    } else if (_step == 1) {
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
    } else {
      setState(() => _step++);
    }
  }

  Future<void> _save() async {
    if (!_demo) {
      if (!_form.currentState!.validate()) return;
      final controller = ref.read(liveConnectionProvider.notifier);
      try {
        final old = ref.read(liveConnectionProvider).saved;
        final token =
            _secret.text.trim().isEmpty && old?.tokenId == _tokenId.text.trim()
            ? await ref.read(connectionStoreProvider).tokenFor(old!)
            : ApiToken(_tokenId.text, _secret.text);
        if (!mounted) return;
        final connected = await controller.connectAndSave(
          name: _name.text.trim(),
          primary: _parsed!,
          kind: _kind,
          localBackup: _addBackup ? ServerAddress.parse(_backup.text) : null,
          token: token,
          approvedFingerprint: _approvedFingerprint,
        );
        if (!mounted) return;
        if (connected) {
          _secret.clear();
          final id = ref.read(liveConnectionProvider).saved!.id;
          ref.read(companionProvider.notifier).select(id);
          context.go('/home');
        } else {
          final failure = ref.read(liveConnectionProvider).failure;
          if ((failure?.problem == ConnectionProblem.certificate ||
                  failure?.problem == ConnectionProblem.certificateChanged) &&
              failure?.certificate?.isCurrent == true) {
            final approved = await showDialog<bool>(
              context: context,
              builder: (context) => AlertDialog(
                title: const Text('Check your server certificate'),
                content: SingleChildScrollView(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      SelectableText(_parsed!.url),
                      const SizedBox(height: 12),
                      const Text(
                        'Compare this SHA-256 fingerprint with the certificate on your Proxmox server. Trust applies only to this address and certificate.',
                      ),
                      const SizedBox(height: 12),
                      SelectableText(failure!.certificate!.fingerprint),
                      const SizedBox(height: 12),
                      Text('Issuer: ${failure.certificate!.issuer}'),
                      Text(
                        'Valid until ${failure.certificate!.validUntil.toLocal()}',
                      ),
                      const SizedBox(height: 12),
                      const Text(
                        'No credentials were sent to this unverified certificate.',
                      ),
                    ],
                  ),
                ),
                actions: [
                  TextButton(
                    onPressed: () => Navigator.pop(context, false),
                    child: const Text('Cancel'),
                  ),
                  FilledButton(
                    onPressed: () => Navigator.pop(context, true),
                    child: const Text('Trust this certificate'),
                  ),
                ],
              ),
            );
            if (approved == true && mounted) {
              setState(() {
                _approvedOrigin = _parsed!.url;
                _approvedFingerprint = failure!.certificate!.fingerprint;
              });
              await _save();
            }
          }
        }
      } on ConnectionFailure catch (failure) {
        if (mounted) {
          ScaffoldMessenger.of(
            context,
          ).showSnackBar(SnackBar(content: Text(failure.message)));
        }
      } catch (_) {
        if (mounted) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text(
                'Secure storage could not be accessed. Check Keychain access and retry.',
              ),
            ),
          );
        }
      }
      return;
    }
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
    final live = ref.watch(liveConnectionProvider);
    final supported = ref.watch(liveConnectionsSupportedProvider);
    final busy = !_demo && live.busy;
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
                          2 when !_demo => 'Your own key home.',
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
                            _demo
                                ? 'Here’s your demo setup. We’ll use sample resources so you can explore your companion.'
                                : _step == 2
                                ? 'Use a dedicated Proxmox API token. Your main account password stays with you.'
                                : 'I’ll verify your server, read its version and check your token’s permissions.',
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
                          2 when !_demo => _authenticationStep(),
                          _ => _reviewStep(),
                        },
                      ),
                      const SizedBox(height: 28),
                      FilledButton.icon(
                        onPressed: busy || (!_demo && !supported)
                            ? null
                            : _step == _finalStep
                            ? _save
                            : _continue,
                        icon: Icon(
                          _step == _finalStep
                              ? Icons.arrow_forward_rounded
                              : Icons.arrow_forward,
                        ),
                        label: Text(
                          busy
                              ? 'Checking your server…'
                              : _step == _finalStep
                              ? !_demo
                                    ? 'Connect and save'
                                    : editing
                                    ? 'Save demo changes'
                                    : 'Open my demo companion'
                              : 'Continue',
                        ),
                      ),
                      const SizedBox(height: 10),
                      if (_step > 0)
                        TextButton(
                          onPressed: busy
                              ? null
                              : () => setState(() => _step--),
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
                      if (!_demo && live.failure != null) ...[
                        MessagePanel(
                          title: 'Let’s check this connection',
                          message: live.failure!.message,
                        ),
                        const SizedBox(height: 14),
                      ],
                      if (!_demo && !supported) ...[
                        const MessagePanel(
                          title: 'Connect from the macOS app',
                          message:
                              'Real server connections are available on macOS first. You can explore sample mode here.',
                        ),
                        TextButton(
                          onPressed: () => context.go('/?demo=1'),
                          child: const Text('Use demo setup'),
                        ),
                      ],
                      Text(
                        _demo
                            ? 'Demo mode · No server requests or credentials.\nYour setup stays in this app session.'
                            : 'Your token stays in this device’s secure storage.\nNo hosted account is needed.',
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
        Text(
          _demo
              ? 'One server, with its primary and optional backup address. No connection has been tested.'
              : 'One server, with its primary and optional backup address. The backup will only be enabled when its certificate matches the primary.',
        ),
        if (!_demo) ...[
          const SizedBox(height: 10),
          DetailLine('API token ID', _tokenId.text.trim()),
        ],
        const SizedBox(height: 12),
        TextButton.icon(
          onPressed: !_demo && ref.read(liveConnectionProvider).busy
              ? null
              : () => setState(() => _step = 0),
          icon: const Icon(Icons.edit_outlined),
          label: const Text('Edit addresses'),
        ),
      ],
    ),
  );

  Widget _authenticationStep() => Column(
    crossAxisAlignment: CrossAxisAlignment.stretch,
    children: [
      OutlinedButton.icon(
        key: const Key('api-connection-help'),
        onPressed: () => showDialog<void>(
          context: context,
          builder: (_) => const ApiConnectionHelpDialog(),
        ),
        icon: const Icon(Icons.help_outline_rounded),
        label: const Text('API connection help'),
      ),
      const SizedBox(height: 20),
      TextFormField(
        controller: _tokenId,
        key: const Key('api-token-id'),
        autocorrect: false,
        decoration: const InputDecoration(
          labelText: 'API token ID',
          hintText: 'proxmie@pve!proxmie',
          helperText: 'Include the user, realm and token name.',
        ),
        textInputAction: TextInputAction.next,
        validator: (value) {
          try {
            ApiToken(value ?? '', 'validation-only');
            return null;
          } on ConnectionFailure {
            return 'Use user@realm!token-name.';
          }
        },
      ),
      const SizedBox(height: 20),
      TextFormField(
        controller: _secret,
        key: const Key('api-token-secret'),
        obscureText: true,
        autocorrect: false,
        enableSuggestions: false,
        keyboardType: TextInputType.visiblePassword,
        decoration: InputDecoration(
          labelText: 'Token secret',
          helperText: widget.profileId == null
              ? 'Shown once when you create the token in Proxmox.'
              : 'Leave blank to retain the saved token.',
        ),
        textInputAction: TextInputAction.done,
        validator: (value) =>
            (value?.trim().isEmpty ?? true) && widget.profileId == null
            ? 'Enter the token secret.'
            : null,
        onFieldSubmitted: (_) => _continue(),
      ),
      const SizedBox(height: 20),
      const Text(
        'Use PVEAuditor read-only access for both the user and token, with Privilege Separation enabled. The help above walks you through each setting.',
      ),
    ],
  );
}
