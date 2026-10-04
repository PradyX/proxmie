import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../application/live_connection_controller.dart';
import '../domain/live_connection.dart';

/// Setup guidance only: opening this dialog never changes server permissions.
class ApiConnectionHelpDialog extends ConsumerWidget {
  const ApiConnectionHelpDialog({super.key, this.method});
  final AuthenticationMethod? method;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final password =
        (method ??
            ref.watch(liveConnectionProvider).saved?.authenticationMethod) ==
        AuthenticationMethod.password;
    return AlertDialog(
      key: const Key('api-connection-help-dialog'),
      insetPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 24),
      scrollable: true,
      title: Text(
        password ? 'Password connection help' : 'API connection help',
      ),
      content: SizedBox(
        width: 560,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text(
              password
                  ? 'Create a dedicated user with read-only access, then sign in with that user’s password.'
                  : 'Use an account that can manage users and permissions in Proxmox. Follow these five steps for read-only access across your Datacenter.',
            ),
            SizedBox(height: 24),
            _HelpStep(
              number: '1',
              title: 'Create a dedicated user',
              path: 'Datacenter / Permissions / Users / Add',
              children: [
                _Settings(
                  'User name: example\nRealm: Proxmox VE authentication server (pve)\nPassword: set and confirm in Proxmox\nEnabled: checked',
                ),
                Text(
                  password
                      ? 'This creates example@pve. Enter example as the username, select Proxmox VE as the realm, and enter its password in Proxmie. For @pam, the Linux user must already exist on the host and have a password; adding a Proxmox user alone does not create a Linux account.'
                      : 'This creates example@pve. Proxmie uses the token secret, so keep this password in Proxmox. If you already have a dedicated user, use its exact name and realm instead. For example@pam, replace @pve with @pam throughout this guide.',
                ),
              ],
            ),
            _HelpStep(
              number: '2',
              title: 'Give the user read-only access',
              path: 'Datacenter / Permissions / Add / User Permission',
              children: [
                _Settings(
                  'Path: /\nUser: example@pve\nRole: PVEAuditor\nPropagate: checked',
                ),
                Text(
                  'Choose PVEAuditor from the Role dropdown here. It is a built-in read-only role; you do not need to create a custom role in Roles.',
                ),
              ],
            ),
            if (password)
              const _HelpStep(
                number: '3',
                title: 'Sign in on the same setup screen',
                children: [
                  _Settings(
                    'Authentication: Username & password\nUsername: example\nRealm: Proxmox VE (pve)\nPassword: the password for this user',
                  ),
                  Text(
                    'Use the correct realm. Proxmie securely saves the password on this device. If this account requires 2FA, a prompt offers only its available authenticator codes, recovery keys or Yubico OTP. Codes are never saved. WebAuthn/U2F security-key login is not supported yet; use an API token for those accounts. Keep 2FA enabled in Proxmox.',
                  ),
                ],
              )
            else ...[
              _HelpStep(
                number: '3',
                title: 'Create the API token',
                path: 'Datacenter / Permissions / API Tokens / Add',
                children: [
                  _Settings(
                    'User: example@pve\nToken ID: token-name\nPrivilege Separation: checked',
                  ),
                  Text(
                    'Token ID in this Proxmox form is just the short name: token-name. Choose an expiry date that suits you, then add the token. Copy its secret when it appears; Proxmox shows it only once.',
                  ),
                ],
              ),
              _HelpStep(
                number: '4',
                title: 'Give the token read-only access too',
                path: 'Datacenter / Permissions / Add / API Token Permission',
                children: [
                  _Settings(
                    'Path: /\nAPI Token: example@pve!token-name\nRole: PVEAuditor\nPropagate: checked',
                  ),
                  Text(
                    'Keep Privilege Separation enabled. The token can use only permissions granted to both the user and the token, so both permission entries are needed.',
                  ),
                  SizedBox(height: 10),
                  Text(
                    'The Permissions window under Users displays existing grants. Add them from the main Datacenter / Permissions page using Add.',
                  ),
                ],
              ),
              _HelpStep(
                number: '5',
                title: 'Enter the token in Proxmie',
                children: [
                  _Settings(
                    'API token ID: example@pve!token-name\nToken secret: the secret shown when you created the token',
                  ),
                  Text(
                    'Use your actual user, realm and token name. For the same example in the PAM realm, the full ID is example@pam!token-name. Paste the secret into the Token secret field, then continue to Connect and save.',
                  ),
                ],
              ),
            ],
            Text(
              password
                  ? 'Missing resources? Check the user’s PVEAuditor permission at Path / with Propagate. Sign-in rejected? Check the username, realm, password, enabled user and expiry.'
                  : 'Permission denied or missing resources? Check both permission entries, Path / and Propagate. Token rejected? Check the full ID, secret, enabled user and expiry date.',
            ),
            SizedBox(height: 16),
            Text(
              'Storage and backups: PVEAuditor supports capacity and recent server-wide backup activity. Proxmox may hide individual backup files behind privileges beyond audit access. Keep the read-only role; Proxmie does not need storage-write permissions to show recent activity.',
            ),
            SizedBox(height: 16),
            Text(
              'Optional power actions',
              style: TextStyle(fontWeight: FontWeight.bold),
            ),
            SizedBox(height: 8),
            Text(
              'For Start and Graceful shutdown on one VM or LXC, create or edit a role such as ProxmiePower with VM.Audit and VM.PowerMgmt under Datacenter / Permissions / Roles. Assign that role at /vms/ID to ${password ? 'the signed-in user' : 'both the dedicated user and the exact separated API token used by Proxmie'}, replacing ID with the VM or LXC’s ID. A role at this VM/LXC path can replace inherited roles, so VM.Audit must be included to keep the VM or LXC visible. Keep the existing PVEAuditor grants at /${password ? '' : ' and privilege separation'}. Then choose Recheck permissions on the VM or LXC. Power access also permits other power changes through Proxmox; enable it only when wanted. HA-managed VMs and LXCs use Proxmox’s HA controls.',
            ),
          ],
        ),
      ),
      actions: [
        TextButton(
          key: const Key('close-api-connection-help'),
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Got it'),
        ),
      ],
    );
  }
}

class _HelpStep extends StatelessWidget {
  const _HelpStep({
    required this.number,
    required this.title,
    this.path,
    required this.children,
  });
  final String number;
  final String title;
  final String? path;
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Padding(
      padding: const EdgeInsets.only(bottom: 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text('$number. $title', style: theme.textTheme.titleMedium),
          if (path != null) ...[
            const SizedBox(height: 8),
            SelectableText(
              path!,
              style: theme.textTheme.bodyMedium?.copyWith(
                color: theme.colorScheme.primary,
              ),
            ),
          ],
          const SizedBox(height: 12),
          ...children,
        ],
      ),
    );
  }
}

class _Settings extends StatelessWidget {
  const _Settings(this.text);
  final String text;

  @override
  Widget build(BuildContext context) => Container(
    margin: const EdgeInsets.only(bottom: 12),
    padding: const EdgeInsets.all(14),
    decoration: BoxDecoration(
      color: Theme.of(context).colorScheme.surfaceContainerLow,
      borderRadius: BorderRadius.circular(12),
    ),
    child: SelectableText(text),
  );
}
