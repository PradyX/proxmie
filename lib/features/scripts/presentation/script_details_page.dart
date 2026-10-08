import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:intl/intl.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../shared/widgets/companion_widgets.dart';
import '../application/catalog_controller.dart';
import '../domain/script_catalog.dart';
import '../domain/installation.dart';
import '../data/installation_runner.dart';
import 'script_icon_badge.dart';
import 'scripts_page.dart';

class ScriptDetailsPage extends ConsumerWidget {
  const ScriptDetailsPage({super.key, required this.slug});
  final String slug;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final state = ref.watch(scriptCatalogProvider);
    final favorites = ref.watch(scriptFavoritesProvider);
    final entry = state.catalog?.entry(slug);
    final adapter = entry == null ? null : InstallationAdapters.forEntry(entry);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Align(
          alignment: Alignment.centerLeft,
          child: TextButton.icon(
            onPressed: () => context.go('/scripts'),
            icon: const Icon(Icons.arrow_back),
            label: const Text('Community Scripts'),
          ),
        ),
        const SizedBox(height: 16),
        if (entry == null)
          MessagePanel(
            title: state.loading || !state.ready
                ? 'Loading script details'
                : 'Script unavailable',
            message:
                state.failure ??
                'This entry is not in the current catalog. Browse the catalog or refresh it to check upstream.',
            busy: state.loading || !state.ready,
          )
        else ...[
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              ScriptIconBadge(entry: entry, size: 56),
              const SizedBox(width: 16),
              Expanded(
                child: Text(
                  entry.name,
                  style: Theme.of(context).textTheme.headlineMedium,
                ),
              ),
            ],
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              StatusTag(
                label: entry.target.label,
                icon: targetIcon(entry.target),
              ),
              StatusTag(
                label: 'Upstream: ${entry.status.label}',
                icon: Icons.public,
              ),
              StatusTag(
                label: adapter == null
                    ? 'Proxmie: Browse only'
                    : 'Proxmie: Installation pilot',
                icon: adapter == null
                    ? Icons.visibility_outlined
                    : Icons.science_outlined,
              ),
            ],
          ),
          const SizedBox(height: 20),
          Text(
            entry.description.isEmpty
                ? 'No description supplied by upstream.'
                : entry.description,
          ),
          const SizedBox(height: 20),
          OutlinedButton.icon(
            onPressed: favorites.ready && !favorites.saving
                ? () => ref
                      .read(scriptFavoritesProvider.notifier)
                      .toggle(entry.slug)
                : null,
            icon: Icon(
              favorites.slugs.contains(entry.slug)
                  ? Icons.star_rounded
                  : Icons.star_outline,
            ),
            label: Text(
              favorites.slugs.contains(entry.slug)
                  ? 'Remove favorite'
                  : 'Save favorite',
            ),
          ),
          if (favorites.error != null) ...[
            const SizedBox(height: 12),
            Text(favorites.error!),
          ],
          const SizedBox(height: 24),
          if (adapter == null)
            MessagePanel(
              title: 'Installation unavailable',
              message: entry.integrationReason,
              icon: Icons.fact_check_outlined,
            )
          else ...[
            const MessagePanel(
              title: 'Reviewed installation pilot',
              message:
                  'Configuration, exact-target checks, internal execution, and durable recovery are implemented. Live installation and interruption acceptance are pending. Use a new disposable LXC for testing.',
              icon: Icons.science_outlined,
            ),
            const SizedBox(height: 12),
            FilledButton.icon(
              onPressed: () => context.go('/scripts/$slug/install'),
              icon: const Icon(Icons.tune),
              label: const Text('Configure installation'),
            ),
          ],
          const SizedBox(height: 20),
          CompanionPanel(
            title: 'Target and requirements',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _Fact(label: 'Flow', value: entry.target.label),
                _Fact(label: 'Platform', value: entry.platformLabel),
                _Fact(
                  label: 'Runs on (upstream)',
                  value: entry.executesOn.isEmpty
                      ? 'Unknown'
                      : entry.executesOn.join(', '),
                ),
                _Fact(
                  label: 'Architecture (upstream)',
                  value: entry.architectures.isEmpty
                      ? 'Unknown'
                      : entry.architectures.join(', '),
                ),
                _Fact(
                  label: 'Privileged container (upstream)',
                  value: entry.privileged == null
                      ? 'Unknown'
                      : entry.privileged!
                      ? 'Listed as required'
                      : 'Listed as not required',
                ),
                _Fact(
                  label: 'Upstream update support',
                  value: entry.updateable == null
                      ? 'Unknown'
                      : entry.updateable!
                      ? 'Listed as available'
                      : 'Listed as unavailable',
                ),
                _Fact(
                  label: 'Proxmox / OS versions',
                  value: adapter == null
                      ? 'Not verified for installation'
                      : 'Proxmox VE 8 / 9 · Debian 13 amd64 template',
                ),
                _Fact(
                  label: 'CPU / memory / disk',
                  value: adapter == null
                      ? 'Defaults need script revision review'
                      : '1 CPU · 512 MiB memory · 2 GiB disk (minimum and default)',
                ),
                _Fact(
                  label: 'Storage / network / startup',
                  value: adapter == null
                      ? 'Adapter-specific; not verified'
                      : 'rootdir storage · active bridge · IPv4 DHCP or static / VLAN · temporary startup; finishes stopped, on-boot off',
                ),
                _Fact(
                  label: 'Authentication',
                  value: adapter == null
                      ? 'Catalog needs no shell credentials. No execution adapter is enabled for this entry.'
                      : 'root@pam password sign-in · Sys.Console · pinned internal node termproxy',
                ),
                if (entry.target == ScriptTarget.createLxc ||
                    entry.target == ScriptTarget.createVm)
                  _Fact(
                    label: 'Creation owner',
                    value: adapter == null
                        ? 'A reviewed adapter must have one owner. Never create through the API and then run another guest-creation script.'
                        : 'Proxmie creates one exact LXC through its reviewed node runner, then runs a guest-only installer. The upstream creation script is not executed.',
                  ),
                if (adapter != null) ...[
                  _Fact(
                    label: 'Pinned application',
                    value: '${adapter.name} ${adapter.applicationVersion}',
                  ),
                  const _Fact(
                    label: 'Privileges and access',
                    value:
                        'Unprivileged · no nesting, device passthrough, root password, or SSH setup',
                  ),
                ],
                if (entry.target == ScriptTarget.host)
                  const _Fact(
                    label: 'Host changes',
                    value:
                        'Requires a node-focused review of configuration, services and reboot impact.',
                  ),
                if (entry.target == ScriptTarget.guestAddon)
                  const _Fact(
                    label: 'Existing guest',
                    value:
                        'Requires exact guest targeting, compatibility checks and recovery planning.',
                  ),
              ],
            ),
          ),
          const SizedBox(height: 20),
          CompanionPanel(
            title: 'Source and trust',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                _Fact(label: 'Publisher', value: 'Community Scripts'),
                _Fact(
                  label: 'Upstream last update',
                  value: entry.updated == null
                      ? 'Unknown'
                      : DateFormat(
                          'd MMM yyyy',
                        ).format(entry.updated!.toLocal()),
                ),
                _Fact(
                  label: 'Source revision',
                  value: adapter != null
                      ? InstallationAdapter.sourceRevision
                      : entry.source == null
                      ? 'Unknown'
                      : entry.source!.pathSegments.contains('main')
                      ? 'Moving main branch; no approved immutable revision'
                      : 'Catalog-linked revision; not approved for execution',
                ),
                _Fact(
                  label: 'Dependencies',
                  value: adapter == null
                      ? 'Shared helpers and application downloads need separate review. Pinning an entry file alone does not pin everything it runs.'
                      : 'Shared engine reviewed at ${InstallationAdapter.reviewedCoreRevision}, excluded from execution. Proxmie guest-only adapter pins the application archive; signed Debian packages remain repository-managed.',
                ),
                if (adapter != null) ...[
                  _Fact(
                    label: 'Adapter revision',
                    value: InstallationAdapter.runnerRevision,
                  ),
                  _Fact(
                    label: 'Adapter code SHA-256',
                    value: InstallationRunner.codeDigest(adapter),
                  ),
                  _Fact(
                    label: 'Application archive SHA-256',
                    value: adapter.artifactSha256,
                  ),
                  _Fact(
                    label: 'Application license',
                    value: adapter.applicationLicense,
                  ),
                  const _Fact(
                    label: 'Download trust',
                    value:
                        'Release checksum reviewed from GitHub metadata; no independent publisher signature is claimed. Template provenance is the selected Proxmox template.',
                  ),
                ],
                const _Fact(
                  label: 'License',
                  value:
                      'ProxmoxVE script code is MIT licensed (tteck / community-scripts ORG, 2021–2026). Catalog text, logos and installed apps have their own provenance.',
                ),
                if (entry.icon != null)
                  const _Fact(
                    label: 'App icon',
                    value:
                        'From selfh.st/icons, linked by Community Scripts. CC BY 4.0; displayed unchanged. App trademarks belong to their owners.',
                  ),
                Wrap(
                  spacing: 12,
                  runSpacing: 8,
                  children: [
                    _PublicLink(label: 'Upstream page', uri: entry.catalogUrl),
                    if (entry.source != null)
                      _PublicLink(label: 'Script source', uri: entry.source!),
                    if (adapter != null)
                      _PublicLink(
                        label: 'Reviewed source revision',
                        uri: adapter.reviewedSource,
                      ),
                    _PublicLink(
                      label: 'Script license',
                      uri: Uri.parse(
                        'https://github.com/community-scripts/ProxmoxVE/blob/main/LICENSE',
                      ),
                    ),
                    if (entry.icon != null) ...[
                      _PublicLink(
                        label: 'Icon collection',
                        uri: Uri.https('selfh.st', '/icons/'),
                      ),
                      _PublicLink(
                        label: 'Icon license',
                        uri: Uri.https(
                          'github.com',
                          '/selfhst/icons/blob/main/LICENSE',
                        ),
                      ),
                    ],
                  ],
                ),
              ],
            ),
          ),
          const SizedBox(height: 20),
          Text(
            'Catalog checked ${DateFormat('d MMM yyyy, HH:mm').format(state.catalog!.fetchedAt.toLocal())}.${state.failure == null ? '' : ' Refresh failed; showing saved details.'}',
            style: Theme.of(context).textTheme.bodySmall,
          ),
        ],
      ],
    );
  }
}

class _Fact extends StatelessWidget {
  const _Fact({required this.label, required this.value});
  final String label, value;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 14),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          label,
          style: Theme.of(context).textTheme.labelLarge?.copyWith(
            color: Theme.of(context).colorScheme.onSurfaceVariant,
          ),
        ),
        const SizedBox(height: 3),
        Text(value),
      ],
    ),
  );
}

class _PublicLink extends StatelessWidget {
  const _PublicLink({required this.label, required this.uri});
  final String label;
  final Uri uri;
  @override
  Widget build(BuildContext context) => OutlinedButton.icon(
    icon: const Icon(Icons.open_in_new, size: 18),
    label: Text(label),
    onPressed: () async {
      var opened = false;
      try {
        opened = await launchUrl(uri, mode: LaunchMode.externalApplication);
      } catch (_) {
        /* Fixed message only; no raw URL errors. */
      }
      if (!opened && context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('This source link could not be opened.'),
          ),
        );
      }
    },
  );
}
