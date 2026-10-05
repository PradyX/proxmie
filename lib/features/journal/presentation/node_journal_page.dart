import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/connections/presentation/api_connection_help_dialog.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';

import '../../inventory/presentation/live_resource_pages.dart';
import '../application/node_journal_controller.dart';
import '../application/journal_filter.dart';
import '../domain/journal_entry.dart';

/// Bounded node journal viewer. Explicit load only — no background polling.
/// A missing Sys.Syslog permission renders as "not monitored", never as
/// zero errors. Raw lines are shown capped and control-stripped; there is no
/// export path in this increment.
class NodeJournalPage extends ConsumerStatefulWidget {
  const NodeJournalPage({super.key, required this.node});
  final String node;

  @override
  ConsumerState<NodeJournalPage> createState() => _NodeJournalPageState();
}

class _NodeJournalPageState extends ConsumerState<NodeJournalPage> {
  String? _loadedNode;

  @override
  Widget build(BuildContext context) {
    final state = ref.watch(nodeJournalProvider);
    // One automatic load per node visit; every later read is explicit.
    if (_loadedNode != widget.node && !state.loading) {
      _loadedNode = widget.node;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) ref.read(nodeJournalProvider.notifier).load(widget.node);
      });
    }
    return LiveInventoryFrame(
      title: 'Journal · ${widget.node}',
      subtitle: 'Reviewed system log observations for this host.',
      back: '/nodes/${Uri.encodeComponent(widget.node)}',
      builder: (data, fresh) {
        final children = <Widget>[];
        if (state.connectionId != data.connectionId) {
          children.add(
            const MessagePanel(
              title: 'Journal not loaded.',
              message:
                  'Open this page again from the node screen after the '
                  'connection is active.',
            ),
          );
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: children,
          );
        }
        children.add(_Header(state: state, node: widget.node));
        if (state.failure != null) {
          children.add(
            MessagePanel(
              title: state.monitored
                  ? 'The last read failed.'
                  : 'Not monitored.',
              message: state.failure!.message,
            ),
          );
          if (state.failure!.problem.name == 'permission') {
            children.add(
              Align(
                alignment: Alignment.centerLeft,
                child: OutlinedButton(
                  onPressed: () => showDialog<void>(
                    context: context,
                    builder: (_) => const ApiConnectionHelpDialog(),
                  ),
                  child: const Text('Why can’t I read this?'),
                ),
              ),
            );
          }
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: children,
          );
        }
        if (state.monitored && !state.loading) {
          final kernelObservations = state.entries
              .where((e) => e.kernel)
              .toList();
          if (kernelObservations.isNotEmpty) {
            children.add(const SizedBox(height: 16));
            children.add(
              CompanionPanel(
                title:
                    'Kernel journal observations · ${kernelObservations.length}',
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Text(
                      'Selected kernel journal records for review. This is not '
                      'a complete live dmesg ring buffer and does not claim to '
                      'be one.',
                      style: Theme.of(context).textTheme.bodySmall,
                    ),
                    for (final entry in kernelObservations.take(12))
                      _EntryTile(entry: entry),
                    if (kernelObservations.length > 12)
                      Padding(
                        padding: const EdgeInsets.only(top: 6),
                        child: Text(
                          '${kernelObservations.length - 12} more kernel '
                          'records in the filtered list below.',
                          style: Theme.of(context).textTheme.bodySmall,
                        ),
                      ),
                  ],
                ),
              ),
            );
          }
          if (state.findings.isNotEmpty) {
            children.add(const SizedBox(height: 16));
            children.add(
              CompanionPanel(
                title: 'Reviewed observations',
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    for (final finding in state.findings)
                      _FindingTile(finding: finding),
                  ],
                ),
              ),
            );
          }
          children.add(const SizedBox(height: 16));
          children.add(_FilterBar(state: state, node: widget.node));
          children.add(const SizedBox(height: 8));
          final visible = state.filter.apply(state.entries);
          children.add(
            CompanionPanel(
              title: _entriesTitle(state, visible.length),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (state.entries.isEmpty)
                    const Text(
                      'The read returned no entries for this window. This is '
                      'what the endpoint answered, not a promise that nothing '
                      'was logged before it.',
                    )
                  else if (visible.isEmpty)
                    const Text(
                      'No entries match the current filters. The window itself '
                      'is not empty.',
                    ),
                  for (final entry in visible.take(120))
                    _EntryTile(entry: entry),
                  if (visible.length > 120)
                    Padding(
                      padding: const EdgeInsets.only(top: 8),
                      child: Text(
                        '${visible.length - 120} older matching entries kept '
                        'out of this view.',
                        style: Theme.of(context).textTheme.bodySmall,
                      ),
                    ),
                ],
              ),
            ),
          );
        }
        return Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: children,
        );
      },
    );
  }
}

String _entriesTitle(JournalState state, int visibleCount) {
  final flags = [
    if (state.partial) 'partial window',
    if (state.capped) 'bounded',
  ];
  final suffix = flags.isEmpty ? '' : ' · ${flags.join(', ')}';
  final shown = visibleCount == state.entries.length
      ? '${state.entries.length}'
      : '$visibleCount of ${state.entries.length}';
  return 'Recent entries$suffix · $shown';
}

class _FilterBar extends ConsumerStatefulWidget {
  const _FilterBar({required this.state, required this.node});
  final JournalState state;
  final String node;

  @override
  ConsumerState<_FilterBar> createState() => _FilterBarState();
}

class _FilterBarState extends ConsumerState<_FilterBar> {
  final _search = TextEditingController();

  @override
  void dispose() {
    _search.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final filter = widget.state.filter;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        TextField(
          controller: _search,
          decoration: InputDecoration(
            prefixIcon: const Icon(Icons.search),
            hintText: 'Search this window',
            isDense: true,
            suffixIcon: filter.search.isEmpty
                ? null
                : IconButton(
                    icon: const Icon(Icons.close, size: 18),
                    onPressed: () {
                      _search.clear();
                      ref
                          .read(nodeJournalProvider.notifier)
                          .updateFilter(filter.copyWithClearSearch());
                    },
                  ),
          ),
          onChanged: (value) => ref
              .read(nodeJournalProvider.notifier)
              .updateFilter(filter.withSearch(value)),
        ),
        const SizedBox(height: 8),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            // A bordered pill matching the segmented buttons' height so the
            // row lines up instead of the dropdown floating at its own size.
            Container(
              height: 40,
              padding: const EdgeInsets.symmetric(horizontal: 12),
              decoration: BoxDecoration(
                border: Border.all(
                  color: Theme.of(context).colorScheme.outlineVariant,
                ),
                borderRadius: BorderRadius.circular(20),
              ),
              child: DropdownButtonHideUnderline(
                child: DropdownButton<JournalSeverityFilter>(
                  value: filter.severity,
                  isDense: true,
                  borderRadius: BorderRadius.circular(12),
                  items: [
                    for (final option in JournalSeverityFilter.values)
                      DropdownMenuItem(
                        value: option,
                        child: Text(option.label),
                      ),
                  ],
                  onChanged: (value) => ref
                      .read(nodeJournalProvider.notifier)
                      .updateFilter(
                        filter.withSeverity(value ?? filter.severity),
                      ),
                ),
              ),
            ),
            SizedBox(
              height: 40,
              child: SegmentedButton<JournalSourceFilter>(
                segments: const [
                  ButtonSegment(
                    value: JournalSourceFilter.all,
                    label: Text('All'),
                  ),
                  ButtonSegment(
                    value: JournalSourceFilter.kernel,
                    label: Text('Kernel'),
                  ),
                  ButtonSegment(
                    value: JournalSourceFilter.services,
                    label: Text('Services'),
                  ),
                ],
                selected: {filter.source},
                showSelectedIcon: false,
                style: const ButtonStyle(visualDensity: VisualDensity.compact),
                onSelectionChanged: (selection) => ref
                    .read(nodeJournalProvider.notifier)
                    .updateFilter(filter.withSource(selection.first)),
              ),
            ),
          ],
        ),
      ],
    );
  }
}

class _Header extends ConsumerWidget {
  const _Header({required this.state, required this.node});
  final JournalState state;
  final String node;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    return Row(
      children: [
        Expanded(
          child: Text(
            state.monitored
                ? 'Monitored · bounded read'
                : state.permissionChecked
                ? 'Not monitored · missing journal permission'
                : 'Checking journal access…',
            style: Theme.of(context).textTheme.bodyMedium,
          ),
        ),
        IconButton(
          tooltip: 'Load recent journal again',
          onPressed: state.loading
              ? null
              : () => ref.read(nodeJournalProvider.notifier).load(node),
          icon: state.loading
              ? const SizedBox(
                  width: 18,
                  height: 18,
                  child: CircularProgressIndicator(strokeWidth: 2),
                )
              : const Icon(Icons.refresh),
        ),
      ],
    );
  }
}

class _FindingTile extends StatelessWidget {
  const _FindingTile({required this.finding});
  final JournalFinding finding;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final at = finding.last;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                finding.kind == 'severe'
                    ? Icons.report_outlined
                    : Icons.bug_report_outlined,
                size: 18,
                color: theme.colorScheme.error,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  finding.count == 1
                      ? finding.label
                      : '${finding.label} · ${finding.count} messages',
                  style: theme.textTheme.titleSmall,
                ),
              ),
              if (at != null)
                Text(
                  MaterialLocalizations.of(
                    context,
                  ).formatTimeOfDay(TimeOfDay.fromDateTime(at.toLocal())),
                  style: theme.textTheme.bodySmall,
                ),
            ],
          ),
          const SizedBox(height: 4),
          Text(
            finding.example.message,
            maxLines: 3,
            overflow: TextOverflow.ellipsis,
            style: theme.textTheme.bodySmall,
          ),
        ],
      ),
    );
  }
}

class _EntryTile extends StatelessWidget {
  const _EntryTile({required this.entry});
  final JournalEntry entry;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final at = entry.timestamp?.toLocal();
    final label = entry.kernel
        ? 'kernel'
        : entry.unit ?? entry.identifier ?? 'unknown';
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Container(
                width: 8,
                height: 8,
                decoration: BoxDecoration(
                  shape: BoxShape.circle,
                  color: entry.severity.isProblem
                      ? theme.colorScheme.error
                      : theme.disabledColor,
                ),
              ),
              const SizedBox(width: 8),
              Text(label, style: theme.textTheme.labelSmall),
              const SizedBox(width: 8),
              if (at != null)
                Text(
                  MaterialLocalizations.of(
                    context,
                  ).formatTimeOfDay(TimeOfDay.fromDateTime(at)),
                  style: theme.textTheme.labelSmall,
                ),
            ],
          ),
          Text(
            entry.message,
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
            style: theme.textTheme.bodySmall,
          ),
        ],
      ),
    );
  }
}
