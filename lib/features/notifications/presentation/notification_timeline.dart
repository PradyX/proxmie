import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:go_router/go_router.dart';
import 'package:intl/intl.dart';
import 'package:proxmie/core/theme/appearance_surfaces.dart';

import '../application/notification_history_controller.dart';
import '../domain/notification_history.dart';
import 'notification_labels.dart';

/// Observation time owns the timeline. A server task's original timestamp is
/// separate evidence and must never move a newly observed event to an old day.
class NotificationTimeline extends StatelessWidget {
  const NotificationTimeline({
    super.key,
    required this.events,
    required this.now,
    required this.enabled,
  });

  final List<NoticeEvent> events;
  final DateTime now;
  final bool enabled;

  @override
  Widget build(BuildContext context) {
    final ordered = events.indexed.toList()
      ..sort((a, b) {
        final time = b.$2.observedAt.compareTo(a.$2.observedAt);
        return time == 0 ? a.$1.compareTo(b.$1) : time;
      });
    final days = <DateTime, List<NoticeEvent>>{};
    for (final (_, event) in ordered) {
      final day = DateUtils.dateOnly(event.observedAt.toLocal());
      (days[day] ??= []).add(event);
    }
    final today = DateUtils.dateOnly(now.toLocal());
    final yesterday = DateTime(today.year, today.month, today.day - 1);
    final colors = Theme.of(context).colorScheme;
    return FrostedPanel(
      borderRadius: BorderRadius.circular(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final group in days.entries) ...[
            Padding(
              key: ValueKey('notification-day-${group.key.toIso8601String()}'),
              padding: const EdgeInsets.only(top: 8, bottom: 16),
              child: LayoutBuilder(
                builder: (context, constraints) => Row(
                  children: [
                    ConstrainedBox(
                      constraints: BoxConstraints(
                        maxWidth: constraints.maxWidth * .8,
                      ),
                      child: Text(
                        group.key == today
                            ? 'Today · ${DateFormat.MMMd().format(group.key)}'
                            : group.key == yesterday
                            ? 'Yesterday · ${DateFormat.MMMd().format(group.key)}'
                            : DateFormat.yMMMd().format(group.key),
                        style: Theme.of(context).textTheme.labelMedium
                            ?.copyWith(color: colors.onSurfaceVariant),
                      ),
                    ),
                    const SizedBox(width: 12),
                    const Expanded(child: Divider()),
                  ],
                ),
              ),
            ),
            for (var index = 0; index < group.value.length; index++)
              _TimelineEntry(
                key: ValueKey('timeline-${group.value[index].id}'),
                event: group.value[index],
                enabled: enabled,
                last: index == group.value.length - 1,
              ),
          ],
        ],
      ),
    );
  }
}

class _TimelineEntry extends StatelessWidget {
  const _TimelineEntry({
    super.key,
    required this.event,
    required this.enabled,
    required this.last,
  });

  final NoticeEvent event;
  final bool enabled, last;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final colors = theme.colorScheme;
    final severity = event.code.severity;
    final tone = switch (severity) {
      NoticeSeverity.information => colors.primary,
      NoticeSeverity.warning => colors.tertiary,
      NoticeSeverity.critical => colors.error,
    };
    final labelStyle = theme.textTheme.labelMedium?.copyWith(
      color: colors.onSurfaceVariant,
    );
    const radius = BorderRadius.all(Radius.circular(16));
    return CustomPaint(
      painter: _TimelineRail(
        line: colors.outlineVariant,
        dot: tone,
        last: last,
      ),
      child: Padding(
        padding: const EdgeInsets.only(left: 32, bottom: 20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Wrap(
              spacing: 10,
              runSpacing: 8,
              crossAxisAlignment: WrapCrossAlignment.center,
              children: [
                Text(
                  DateFormat.Hm().format(event.observedAt.toLocal()),
                  style: labelStyle,
                ),
                Container(
                  padding: const EdgeInsets.symmetric(
                    horizontal: 8,
                    vertical: 4,
                  ),
                  decoration: BoxDecoration(
                    border: Border.all(color: colors.outlineVariant),
                    borderRadius: BorderRadius.circular(6),
                  ),
                  child: Text(
                    categoryLabel(event.code.category),
                    style: labelStyle,
                  ),
                ),
                if (severity != NoticeSeverity.information)
                  Text(
                    severityLabel(severity),
                    style: labelStyle?.copyWith(color: tone),
                  ),
                if (!event.read)
                  Tooltip(
                    message: 'Unread event',
                    child: Semantics(
                      label: 'Unread event',
                      child: ExcludeSemantics(
                        child: Icon(
                          Icons.circle,
                          size: 8,
                          color: colors.primary,
                        ),
                      ),
                    ),
                  ),
              ],
            ),
            const SizedBox(height: 10),
            Card(
              margin: EdgeInsets.zero,
              clipBehavior: Clip.antiAlias,
              shape: RoundedRectangleBorder(
                borderRadius: radius,
                side: BorderSide(color: colors.outlineVariant),
              ),
              child: ExpansionTile(
                key: PageStorageKey('event-${event.connectionId}-${event.id}'),
                tilePadding: const EdgeInsets.symmetric(
                  horizontal: 16,
                  vertical: 8,
                ),
                childrenPadding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
                shape: const Border(),
                collapsedShape: const Border(),
                title: Text(
                  event.code.title,
                  style: theme.textTheme.titleSmall,
                ),
                subtitle: event.scope.detail == null
                    ? null
                    : Padding(
                        padding: const EdgeInsets.only(top: 6),
                        child: Text(event.scope.detail!, style: labelStyle),
                      ),
                children: [_EventDetails(event: event, enabled: enabled)],
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _EventDetails extends ConsumerWidget {
  const _EventDetails({required this.event, required this.enabled});
  final NoticeEvent event;
  final bool enabled;

  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final destination = event.scope.route(event.code);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Text(event.code.message),
        const SizedBox(height: 16),
        Wrap(
          spacing: 12,
          runSpacing: 8,
          crossAxisAlignment: WrapCrossAlignment.center,
          children: [
            OutlinedButton(
              onPressed: () => context.go(destination),
              child: Text(switch (event.code.category) {
                NoticeCategory.connection => 'View server',
                NoticeCategory.resources =>
                  event.scope.storage != null
                      ? 'View storage'
                      : event.scope.guestRoute != null
                      ? 'View VM/LXC'
                      : event.scope.node != null
                      ? 'View node'
                      : 'View overview',
                NoticeCategory.operations => 'View activity',
                NoticeCategory.backups =>
                  event.scope.guestRoute != null
                      ? 'View VM/LXC'
                      : 'View storage & backups',
              }),
            ),
            if (event.scope.guestRoute != null &&
                event.scope.guestRoute != destination)
              OutlinedButton(
                onPressed: () => context.go(event.scope.guestRoute!),
                child: Text('View ${event.scope.guestLabel}'),
              ),
            TextButton.icon(
              onPressed: enabled
                  ? () => ref
                        .read(notificationHistoryProvider.notifier)
                        .dismiss(event.id)
                  : null,
              icon: const Icon(Icons.delete_outline, size: 18),
              label: const Text('Remove from history'),
            ),
          ],
        ),
        const SizedBox(height: 8),
        ExpansionTile(
          key: PageStorageKey('evidence-${event.connectionId}-${event.id}'),
          tilePadding: EdgeInsets.zero,
          childrenPadding: const EdgeInsets.only(bottom: 8),
          shape: const Border(),
          collapsedShape: const Border(),
          title: Text(
            'Task & observation details',
            style: Theme.of(context).textTheme.labelMedium,
          ),
          children: [
            Align(
              alignment: Alignment.centerLeft,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Text(severityLabel(event.code.severity)),
                  Text(switch (event.evidence) {
                    EventEvidence.appObservation =>
                      'Change between app observations',
                    EventEvidence.inventoryObservation =>
                      'Change between server inventory reads',
                    EventEvidence.taskResult => 'Confirmed task result',
                    EventEvidence.userReview => 'Explicit user review',
                    EventEvidence.backupTask =>
                      'External backup task observation',
                  }),
                  const SizedBox(height: 8),
                  Text('Observed ${localTime(event.observedAt)}'),
                  if (event.occurredAt != null)
                    Text('Task state recorded ${localTime(event.occurredAt!)}'),
                  if (event.gap) ...[
                    const SizedBox(height: 8),
                    const Text(
                      'Monitoring gap: changes between observations may have been missed.',
                    ),
                  ],
                  const SizedBox(height: 8),
                  Text(switch (event.decision) {
                    AlertDecision.allowed => 'Allowed by alert preferences',
                    AlertDecision.baseline =>
                      'Existing record · quietly imported',
                    AlertDecision.categoryMuted =>
                      'Category muted when observed',
                    AlertDecision.belowSeverity =>
                      'Below selected alert severity',
                    AlertDecision.snoozed => 'Alerts snoozed when observed',
                    AlertDecision.quietHours => 'Observed during quiet hours',
                    AlertDecision.maintenance => 'Observed during maintenance',
                    AlertDecision.cooldown =>
                      'Repeat alert held during cooldown',
                  }),
                ],
              ),
            ),
          ],
        ),
      ],
    );
  }
}

class _TimelineRail extends CustomPainter {
  const _TimelineRail({
    required this.line,
    required this.dot,
    required this.last,
  });
  final Color line, dot;
  final bool last;

  @override
  void paint(Canvas canvas, Size size) {
    final stroke = Paint()
      ..color = line
      ..strokeWidth = 1;
    canvas.drawLine(
      const Offset(10, 0),
      Offset(10, last ? 14 : size.height),
      stroke,
    );
    canvas.drawCircle(const Offset(10, 14), 4, Paint()..color = dot);
  }

  @override
  bool shouldRepaint(_TimelineRail oldDelegate) =>
      line != oldDelegate.line ||
      dot != oldDelegate.dot ||
      last != oldDelegate.last;
}
