import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_staggered_grid_view/flutter_staggered_grid_view.dart';
import 'package:go_router/go_router.dart';
import 'package:intl/intl.dart';

import '../../../shared/widgets/companion_widgets.dart';
import '../application/catalog_controller.dart';
import '../domain/script_catalog.dart';
import '../domain/installation.dart';
import 'script_icon_badge.dart';

class ScriptsPage extends ConsumerStatefulWidget {
  const ScriptsPage({super.key});
  @override
  ConsumerState<ScriptsPage> createState() => _ScriptsPageState();
}

class _ScriptsPageState extends ConsumerState<ScriptsPage> {
  final _search = TextEditingController();
  String? _category;
  ScriptTarget? _target;
  bool _favoritesOnly = false;
  int _limit = 24;

  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  void _change(VoidCallback change) => setState(() {
    change();
    _limit = 24;
  });

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(scriptCatalogProvider);
    final favorites = ref.watch(scriptFavoritesProvider);
    final catalog = state.catalog;
    final category = catalog?.categories.any((c) => c.id == _category) == true
        ? _category
        : null;
    final entries =
        catalog?.filter(
          query: _search.text,
          category: category,
          target: _target,
          favoritesOnly: _favoritesOnly,
          favorites: favorites.slugs,
        ) ??
        [];
    final wide =
        MediaQuery.sizeOf(context).width >= 1100 &&
        MediaQuery.textScalerOf(context).scale(1) < 1.5;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        PageHeading(
          title: 'Community Scripts',
          subtitle:
              'Browse apps and tools for your homelab. Selected entries have reviewed adapters; check their support and validation before installing.',
          action: Wrap(
            spacing: 12,
            runSpacing: 8,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              OutlinedButton.icon(
                onPressed: () => context.go('/scripts/support'),
                icon: const Icon(Icons.fact_check_outlined),
                label: const Text('Supported installations'),
              ),
              OutlinedButton.icon(
                onPressed: state.ready && !state.loading
                    ? () => ref.read(scriptCatalogProvider.notifier).refresh()
                    : null,
                icon: state.loading
                    ? const SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : const Icon(Icons.refresh),
                label: Text(state.loading ? 'Refreshing' : 'Refresh catalog'),
              ),
              if (catalog != null)
                Text(
                  '${catalog.scripts.length} scripts · Checked ${DateFormat('d MMM, HH:mm').format(catalog.fetchedAt.toLocal())}',
                  style: Theme.of(context).textTheme.bodySmall,
                ),
            ],
          ),
        ),
        if (state.failure != null) ...[
          CatalogNotice(
            title: catalog == null
                ? 'Catalog unavailable'
                : 'Showing the saved catalog',
            message:
                '${state.failure!}${state.retryAt == null ? '' : ' Refresh available after ${DateFormat('HH:mm:ss').format(state.retryAt!.toLocal())}.'}',
          ),
          const SizedBox(height: 16),
        ],
        if (state.storageWarning != null) ...[
          CatalogNotice(title: 'Local cache', message: state.storageWarning!),
          const SizedBox(height: 16),
        ],
        if (favorites.error != null) ...[
          CatalogNotice(title: 'Favorites', message: favorites.error!),
          const SizedBox(height: 16),
        ],
        if (catalog == null && state.failure == null)
          const MessagePanel(
            title: 'Loading the catalog',
            message: 'Reading the public Community Scripts catalog.',
            busy: true,
          )
        else if (catalog != null) ...[
          TextField(
            key: const Key('scripts-search'),
            controller: _search,
            decoration: InputDecoration(
              labelText: 'Find an app or tool',
              prefixIcon: const Icon(Icons.search),
              suffixIcon: _search.text.isEmpty
                  ? null
                  : IconButton(
                      tooltip: 'Clear search',
                      onPressed: () => _change(_search.clear),
                      icon: const Icon(Icons.close),
                    ),
            ),
            onChanged: (_) => _change(() {}),
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 8,
            runSpacing: 8,
            children: [
              FilterChip(
                label: const Text('All types'),
                selected: _target == null,
                onSelected: (_) => _change(() => _target = null),
              ),
              for (final target in ScriptTarget.values.where(
                (t) => t != ScriptTarget.unknown,
              ))
                FilterChip(
                  label: Text(target.label),
                  selected: _target == target,
                  onSelected: (_) => _change(
                    () => _target = _target == target ? null : target,
                  ),
                ),
              FilterChip(
                label: const Text('Favorites'),
                avatar: const Icon(Icons.star_outline, size: 18),
                selected: _favoritesOnly,
                onSelected: (_) =>
                    _change(() => _favoritesOnly = !_favoritesOnly),
              ),
            ],
          ),
          const SizedBox(height: 20),
          if (!wide) ...[
            InputDecorator(
              decoration: const InputDecoration(labelText: 'Category'),
              child: DropdownButtonHideUnderline(
                child: DropdownButton<String>(
                  key: const Key('scripts-category'),
                  value: category ?? '',
                  isExpanded: true,
                  itemHeight: null,
                  items: [
                    const DropdownMenuItem(
                      value: '',
                      child: Text('All categories'),
                    ),
                    for (final c in catalog.categories)
                      DropdownMenuItem(
                        value: c.id,
                        child: Padding(
                          padding: const EdgeInsets.symmetric(vertical: 8),
                          child: Text(c.name),
                        ),
                      ),
                  ],
                  onChanged: (v) =>
                      _change(() => _category = v == '' ? null : v),
                ),
              ),
            ),
            const SizedBox(height: 20),
          ],
          Row(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              if (wide) ...[
                SizedBox(
                  width: 200,
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      Text(
                        'Categories',
                        style: Theme.of(context).textTheme.titleSmall,
                      ),
                      const SizedBox(height: 8),
                      _CategoryItem(
                        label: 'All categories',
                        selected: category == null,
                        onTap: () => _change(() => _category = null),
                      ),
                      for (final c in catalog.categories)
                        _CategoryItem(
                          label: c.name,
                          selected: category == c.id,
                          onTap: () => _change(() => _category = c.id),
                        ),
                    ],
                  ),
                ),
                const SizedBox(width: 20),
              ],
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text(
                      '${entries.length} ${entries.length == 1 ? 'script' : 'scripts'}${_favoritesOnly ? ' in your favorites' : ''}',
                      style: Theme.of(context).textTheme.titleSmall,
                    ),
                    const SizedBox(height: 12),
                    if (entries.isEmpty)
                      MessagePanel(
                        title: _favoritesOnly
                            ? 'No matching favorites'
                            : 'No matching scripts',
                        message: 'Try another search, category or target type.',
                        action: TextButton(
                          onPressed: () => _change(() {
                            _search.clear();
                            _category = null;
                            _target = null;
                            _favoritesOnly = false;
                          }),
                          child: const Text('Clear filters'),
                        ),
                      )
                    else
                      LayoutBuilder(
                        builder: (context, box) {
                          final textScale =
                              MediaQuery.textScalerOf(context).scale(16) / 16;
                          final columns =
                              ((box.maxWidth + 16) / (270 * textScale + 16))
                                  .floor()
                                  .clamp(1, 2);
                          return MasonryGridView.count(
                            crossAxisCount: columns,
                            mainAxisSpacing: 16,
                            crossAxisSpacing: 16,
                            padding: EdgeInsets.zero,
                            shrinkWrap: true,
                            primary: false,
                            physics: const NeverScrollableScrollPhysics(),
                            itemCount: entries.length.clamp(0, _limit),
                            itemBuilder: (context, index) {
                              final entry = entries[index];
                              return ScriptCatalogCard(
                                key: ValueKey(entry.slug),
                                entry: entry,
                                favorite: favorites.slugs.contains(entry.slug),
                                canFavorite:
                                    favorites.ready && !favorites.saving,
                                onFavorite: () => ref
                                    .read(scriptFavoritesProvider.notifier)
                                    .toggle(entry.slug),
                              );
                            },
                          );
                        },
                      ),
                    if (entries.length > _limit) ...[
                      const SizedBox(height: 20),
                      OutlinedButton(
                        onPressed: () => setState(() => _limit += 24),
                        child: Text(
                          'Show more (${entries.length - _limit} remaining)',
                        ),
                      ),
                    ],
                  ],
                ),
              ),
            ],
          ),
          const SizedBox(height: 24),
          Text(
            'Catalog by Community Scripts · Installation support is reviewed separately.',
            style: Theme.of(context).textTheme.bodySmall,
          ),
        ],
      ],
    );
  }
}

class _CategoryItem extends StatelessWidget {
  const _CategoryItem({
    required this.label,
    required this.selected,
    required this.onTap,
  });
  final String label;
  final bool selected;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(bottom: 4),
    child: Material(
      color: selected
          ? Theme.of(context).colorScheme.secondaryContainer
          : Colors.transparent,
      borderRadius: BorderRadius.circular(12),
      child: ListTile(
        dense: true,
        selected: selected,
        title: Text(label),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(12)),
        onTap: onTap,
      ),
    ),
  );
}

class ScriptCatalogCard extends StatelessWidget {
  const ScriptCatalogCard({
    super.key,
    required this.entry,
    required this.favorite,
    required this.canFavorite,
    required this.onFavorite,
  });
  final CommunityScript entry;
  final bool favorite, canFavorite;
  final VoidCallback onFavorite;

  @override
  Widget build(BuildContext context) => CompanionPanel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            ScriptIconBadge(entry: entry),
            const SizedBox(width: 12),
            Expanded(
              child: Padding(
                padding: const EdgeInsets.only(top: 2),
                child: Text(
                  entry.name,
                  style: Theme.of(context).textTheme.titleMedium,
                ),
              ),
            ),
            IconButton(
              tooltip: favorite
                  ? 'Remove ${entry.name} from favorites'
                  : 'Favorite ${entry.name}',
              onPressed: canFavorite ? onFavorite : null,
              icon: Icon(
                favorite ? Icons.star_rounded : Icons.star_outline_rounded,
              ),
              color: favorite ? Theme.of(context).colorScheme.primary : null,
            ),
          ],
        ),
        const SizedBox(height: 14),
        Text(
          entry.description.isEmpty
              ? 'No description supplied.'
              : entry.description,
          maxLines: 3,
          overflow: TextOverflow.ellipsis,
        ),
        const SizedBox(height: 16),
        Wrap(
          spacing: 6,
          runSpacing: 6,
          children: [
            StatusTag(
              label: entry.target.label,
              icon: targetIcon(entry.target),
            ),
            if (entry.status != UpstreamScriptStatus.listed)
              StatusTag(label: entry.status.label, icon: Icons.info_outline),
            if (InstallationAdapters.forEntry(entry) != null)
              const StatusTag(
                label: 'Installation pilot',
                icon: Icons.science_outlined,
              ),
          ],
        ),
        const SizedBox(height: 10),
        Text(entry.platformLabel, style: Theme.of(context).textTheme.bodySmall),
        const SizedBox(height: 14),
        OutlinedButton.icon(
          onPressed: () => context.go('/scripts/${entry.slug}'),
          icon: const Icon(Icons.arrow_forward, size: 18),
          label: const Text('View details'),
        ),
      ],
    ),
  );
}

IconData targetIcon(ScriptTarget target) => switch (target) {
  ScriptTarget.createLxc => Icons.inventory_2_outlined,
  ScriptTarget.createVm => Icons.desktop_windows_outlined,
  ScriptTarget.guestAddon => Icons.extension_outlined,
  ScriptTarget.host => Icons.dns_outlined,
  ScriptTarget.unknown => Icons.help_outline,
};

class CatalogNotice extends StatelessWidget {
  const CatalogNotice({super.key, required this.title, required this.message});
  final String title, message;
  @override
  Widget build(BuildContext context) => CompanionPanel(
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(title, style: Theme.of(context).textTheme.titleSmall),
        const SizedBox(height: 6),
        Text(message),
      ],
    ),
  );
}
