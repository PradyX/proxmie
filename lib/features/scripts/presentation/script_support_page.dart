import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';

import '../../../shared/widgets/companion_widgets.dart';
import '../application/catalog_controller.dart';
import '../domain/installation.dart';

class ScriptSupportPage extends ConsumerWidget {
  const ScriptSupportPage({super.key});
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final catalog = ref.watch(scriptCatalogProvider).catalog;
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
        Text(
          'Supported installations',
          style: Theme.of(context).textTheme.headlineMedium,
        ),
        const SizedBox(height: 12),
        const Text(
          'These reviewed adapters ship with Proxmie. Catalog refreshes update browsing metadata; new executable revisions require a reviewed app update. Each platform and application has its own acceptance status.',
        ),
        const SizedBox(height: 20),
        for (final adapter in InstallationAdapters.all) ...[
          CompanionPanel(
            title: '${adapter.name} · ${adapter.applicationVersion}',
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Text(
                  adapter.target.label,
                  style: Theme.of(context).textTheme.titleMedium,
                ),
                const SizedBox(height: 8),
                Text(
                  adapter.withdrawn
                      ? 'Withdrawn from new submissions. Existing run records remain available for reconciliation.'
                      : adapter.acceptanceNote,
                ),
                const SizedBox(height: 8),
                for (final requirement in adapter.requirements)
                  Padding(
                    padding: const EdgeInsets.only(top: 8),
                    child: Text(requirement),
                  ),
                if (!adapter.withdrawn && catalog?.entry(adapter.slug) != null)
                  TextButton(
                    onPressed: () => context.go('/scripts/${adapter.slug}'),
                    child: const Text('Review adapter details'),
                  ),
              ],
            ),
          ),
          const SizedBox(height: 16),
        ],
        const Text(
          'Other catalog entries remain browse only. Updates, uninstall, bulk actions, arbitrary scripts and interactive upstream menus are outside these selected adapters.',
        ),
      ],
    );
  }
}
