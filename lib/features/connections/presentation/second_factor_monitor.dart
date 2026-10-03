import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../application/live_connection_controller.dart';
import '../domain/second_factor.dart';

/// One prompt for initial setup and saved-connection restoration alike.
/// The underlying auth screen and all internal pages stay shared.
class SecondFactorMonitor extends ConsumerStatefulWidget {
  const SecondFactorMonitor({
    super.key,
    required this.navigatorKey,
    required this.child,
  });
  final GlobalKey<NavigatorState> navigatorKey;
  final Widget child;
  @override
  ConsumerState<SecondFactorMonitor> createState() =>
      _SecondFactorMonitorState();
}

class _SecondFactorMonitorState extends ConsumerState<SecondFactorMonitor> {
  DialogRoute<void>? _route;
  SecondFactorPrompt? _shown;

  void _sync() {
    if (!mounted) return;
    final prompt = ref.read(liveConnectionProvider).secondFactor;
    if (identical(prompt, _shown)) return;
    final previous = _route;
    _route = null;
    _shown = null;
    if (previous?.isActive == true) previous!.navigator?.removeRoute(previous);
    if (prompt == null) return;
    final navigator = widget.navigatorKey.currentState;
    final context = navigator?.overlay?.context;
    if (navigator == null || context == null) return;
    final route = DialogRoute<void>(
      context: context,
      barrierDismissible: false,
      builder: (_) => SecondFactorDialog(prompt: prompt),
    );
    _route = route;
    _shown = prompt;
    unawaited(
      navigator.push(route).then((_) {
        if (!mounted) return;
        if (identical(_route, route)) {
          _route = null;
          _shown = null;
        }
        ref.read(liveConnectionProvider.notifier).cancelSecondFactor(prompt);
      }),
    );
  }

  @override
  Widget build(BuildContext context) {
    ref.watch(liveConnectionProvider.select((state) => state.secondFactor));
    WidgetsBinding.instance.addPostFrameCallback((_) => _sync());
    return widget.child;
  }
}

class SecondFactorDialog extends ConsumerStatefulWidget {
  const SecondFactorDialog({super.key, required this.prompt});
  final SecondFactorPrompt prompt;
  @override
  ConsumerState<SecondFactorDialog> createState() => _SecondFactorDialogState();
}

class _SecondFactorDialogState extends ConsumerState<SecondFactorDialog> {
  final _code = TextEditingController();
  final _form = GlobalKey<FormState>();
  late SecondFactor? _factor = widget.prompt.factors.firstOrNull;
  @override
  void dispose() {
    _code.clear();
    _code.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    if (_factor == null ||
        ref.read(liveConnectionProvider).factorSubmitting ||
        !_form.currentState!.validate()) {
      return;
    }
    final code = _code.text;
    _code.clear();
    FocusScope.of(context).unfocus();
    await ref
        .read(liveConnectionProvider.notifier)
        .submitSecondFactor(widget.prompt, _factor!, code);
  }

  @override
  Widget build(BuildContext context) {
    final live = ref.watch(liveConnectionProvider);
    final busy = live.factorSubmitting;
    final colors = Theme.of(context).colorScheme;
    return AlertDialog(
      key: const Key('two-factor-dialog'),
      insetPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 24),
      title: const Text('Verify it’s you'),
      content: SizedBox(
        width: 440,
        child: SingleChildScrollView(
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text(
                'Your Proxmox account has two-factor authentication enabled.',
              ),
              const SizedBox(height: 12),
              Text(
                widget.prompt.username,
                style: Theme.of(context).textTheme.titleSmall,
              ),
              Text(
                widget.prompt.url,
                style: TextStyle(color: colors.onSurfaceVariant),
              ),
              const SizedBox(height: 20),
              if (widget.prompt.factors.length > 1) ...[
                ...widget.prompt.factors.map(
                  (factor) => Padding(
                    padding: const EdgeInsets.only(bottom: 8),
                    child: Semantics(
                      selected: _factor == factor,
                      child: OutlinedButton(
                        key: Key('factor-${factor.name}'),
                        onPressed: busy
                            ? null
                            : () => setState(() {
                                _factor = factor;
                                _code.clear();
                                _form.currentState?.reset();
                              }),
                        style: OutlinedButton.styleFrom(
                          backgroundColor: _factor == factor
                              ? colors.secondaryContainer
                              : null,
                          foregroundColor: _factor == factor
                              ? colors.onSecondaryContainer
                              : null,
                        ),
                        child: Text(_label(factor)),
                      ),
                    ),
                  ),
                ),
                const SizedBox(height: 8),
              ],
              if (_factor != null) ...[
                Form(
                  key: _form,
                  child: TextFormField(
                    key: const Key('second-factor-code'),
                    controller: _code,
                    enabled: !busy,
                    obscureText: true,
                    autocorrect: false,
                    enableSuggestions: false,
                    keyboardType: _factor == SecondFactor.totp
                        ? TextInputType.number
                        : TextInputType.visiblePassword,
                    decoration: InputDecoration(
                      labelText: 'Code',
                      helperText: switch (_factor!) {
                        SecondFactor.totp =>
                          'Enter the current code from your authenticator app.',
                        SecondFactor.recovery =>
                          'Use one of your single-use Proxmox recovery keys. It will be consumed when accepted.',
                        SecondFactor.yubico =>
                          'Touch your YubiKey to enter its Yubico OTP.',
                      },
                      helperMaxLines: 5,
                      errorMaxLines: 3,
                    ),
                    validator: (value) =>
                        validSecondFactorCode(_factor!, value ?? '')
                        ? null
                        : 'Enter a valid ${_label(_factor!).toLowerCase()}.',
                    textInputAction: TextInputAction.done,
                    onFieldSubmitted: (_) => _submit(),
                  ),
                ),
                const SizedBox(height: 16),
                const Text(
                  'Codes stay in memory for this sign-in and are never saved.',
                ),
              ] else ...[
                Text(
                  widget.prompt.hardwareKeyAvailable
                      ? 'This account requires a WebAuthn/U2F security key. Native security-key sign-in is not supported yet. Use an API token, or sign in through Proxmox’s web interface.'
                      : 'The server has no available code-based factors. Check your factors or recovery keys in Proxmox’s web interface.',
                ),
              ],
              if (live.factorError != null) ...[
                const SizedBox(height: 16),
                Semantics(
                  liveRegion: true,
                  child: Text(
                    live.factorError!,
                    style: TextStyle(color: colors.error),
                  ),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => ref
              .read(liveConnectionProvider.notifier)
              .cancelSecondFactor(widget.prompt),
          child: const Text('Cancel sign-in'),
        ),
        if (_factor != null)
          FilledButton(
            key: const Key('verify-second-factor'),
            onPressed: busy ? null : _submit,
            child: Text(busy ? 'Verifying…' : 'Verify and connect'),
          ),
      ],
    );
  }
}

String _label(SecondFactor factor) => switch (factor) {
  SecondFactor.totp => 'Authenticator code',
  SecondFactor.recovery => 'Recovery key',
  SecondFactor.yubico => 'Yubico OTP',
};
