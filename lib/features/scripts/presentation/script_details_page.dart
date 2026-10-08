import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:intl/intl.dart';
import 'package:url_launcher/url_launcher.dart';

import '../../../shared/widgets/companion_widgets.dart';
import '../application/catalog_controller.dart';
import '../domain/script_catalog.dart';
import '../domain/installation.dart';
import '../domain/upstream_script.dart';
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
    final upstream = entry == null ? null : UpstreamScript.fromEntry(entry);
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
                label: upstream == null
                    ? 'Source unavailable'
                    : 'Install with Proxmie',
                icon: upstream == null
                    ? Icons.visibility_outlined
                    : Icons.download_outlined,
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
          if (upstream == null)
            MessagePanel(
              title: 'Script source unavailable',
              message:
                  'Open the upstream page for this app to find its installation instructions.',
              icon: Icons.fact_check_outlined,
            )
          else ...[
            MessagePanel(
              title: 'Installation',
              message: adapter?.lifecycleNote ?? upstream.effects,
              icon: Icons.download_outlined,
            ),
            const SizedBox(height: 12),
          ],
          const SizedBox(height: 12),
          Wrap(
            spacing: 12,
            runSpacing: 8,
            children: [
              FilledButton.icon(
                onPressed: upstream == null
                    ? null
                    : () => context.go('/scripts/$slug/install'),
                icon: const Icon(Icons.download_outlined),
                label: const Text('Install'),
              ),
              OutlinedButton.icon(
                onPressed: upstream == null
                    ? null
                    : () async {
                        await Clipboard.setData(
                          ClipboardData(text: upstream.command),
                        );
                        if (context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            const SnackBar(
                              content: Text('Script command copied'),
                            ),
                          );
                        }
                      },
                icon: const Icon(Icons.copy),
                label: const Text('Copy script'),
              ),
            ],
          ),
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
                      ? 'Follow the upstream script requirements'
                      : adapter.environmentNote,
                ),
                _Fact(
                  label: 'CPU / memory / disk',
                  value: adapter == null
                      ? 'Choose resources in the upstream prompts'
                      : adapter.resourceNote,
                ),
                _Fact(
                  label: 'Storage / network / startup',
                  value: adapter == null
                      ? 'Choose options in the upstream prompts'
                      : adapter.lifecycleNote,
                ),
                _Fact(
                  label: 'Authentication',
                  value: adapter == null
                      ? 'Use a password connection for the node terminal, or copy the script command to run manually.'
                      : 'root@pam password sign-in · Sys.Console · pinned internal node termproxy',
                ),
                if (entry.target == ScriptTarget.createLxc ||
                    entry.target == ScriptTarget.createVm)
                  _Fact(
                    label: 'Creation owner',
                    value: adapter == null
                        ? 'A reviewed adapter must have one owner. Never create through the API and then run another guest-creation script.'
                        : adapter.creationNote,
                  ),
                if (adapter != null) ...[
                  _Fact(
                    label: 'Pinned application',
                    value: '${adapter.name} ${adapter.applicationVersion}',
                  ),
                  _Fact(
                    label: 'Effects and access',
                    value: adapter.lifecycleNote,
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
                      : 'Shared engine reviewed at ${InstallationAdapter.reviewedCoreRevision}, excluded from execution. Proxmie runs its own reviewed adapter. Artifact downloads are pinned where applicable; Debian dependencies remain signed-repository packages.',
                ),
                if (adapter != null) ...[
                  _Fact(label: 'Adapter revision', value: adapter.revision),
                  _Fact(
                    label: 'Adapter code SHA-256',
                    value: InstallationRunner.codeDigest(adapter),
                  ),
                  _Fact(
                    label: 'Application archive SHA-256',
                    value: adapter.artifactSha256.isEmpty
                        ? 'No application download'
                        : adapter.artifactSha256,
                  ),
                  _Fact(
                    label: 'Application license',
                    value: adapter.applicationLicense,
                  ),
                  _Fact(label: 'Download trust', value: adapter.downloadTrust),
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
