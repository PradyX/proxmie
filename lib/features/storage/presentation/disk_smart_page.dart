import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/inventory/domain/live_inventory.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';
import 'package:proxmie/shared/widgets/companion_widgets.dart';
import '../application/disk_smart_controller.dart';
import '../domain/disk.dart';
import '../domain/storage.dart';

/// SMART is a property of one physical disk, and a Proxmox storage is not a
/// disk: it can be a directory, an LVM pool or a ZFS pool spread over several
/// devices. So this screen reads one device at a time, chosen from what the
/// node itself reports, and never guesses which device a mount uses.
class DiskSmartPage extends ConsumerStatefulWidget {
  const DiskSmartPage({super.key, required this.node, required this.storage});
  final String node, storage;
  @override
  ConsumerState<DiskSmartPage> createState() => _DiskSmartPageState();
}

class _DiskSmartPageState extends ConsumerState<DiskSmartPage> {
  String? _device;

  @override
  Widget build(BuildContext context) => LiveInventoryFrame(
    title: 'The disks behind ${widget.storage}.',
    subtitle: 'One device at a time on ${widget.node} · read-only',
    back:
        '/home/storage/${Uri.encodeComponent(widget.node)}/${Uri.encodeComponent(widget.storage)}',
    builder: _contents,
  );

  Widget _contents(LiveInventory data, bool fresh) {
    if (!StorageTarget.validSegment(widget.node) ||
        !StorageTarget.validSegment(widget.storage)) {
      return const MessagePanel(
        title: 'This storage address is not usable.',
        message:
            'Return to All storage and open the drive again. Nothing was sent to the server.',
      );
    }
    final target = DiskTarget(data.connectionId, widget.node);
    final disks = ref.watch(nodeDisksProvider(target));
    final device = _device;
    final smart = device == null
        ? null
        : ref.watch(diskSmartProvider((target: target, device: device)));
    final online = data.nodes.any(
      (n) => n.name == widget.node && n.status == NodeStatus.online,
    );
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        CompanionPanel(
          title: 'Which disk?',
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Text(
                '${widget.storage} is a storage, not a disk: one mount can span several devices. Proxmox reads SMART on ${widget.node} itself, one device per request.',
              ),
              if (!online) ...[
                const SizedBox(height: 8),
                const Text(
                  'This node is not confirmed online, so its devices cannot be read right now.',
                ),
              ],
              const SizedBox(height: 12),
              if (disks.loading) const LinearProgressIndicator(),
              if (disks.failure != null) ...[
                const SizedBox(height: 8),
                Text(disks.failure!.message),
              ],
              if (disks.blockedReason != null) ...[
                const SizedBox(height: 8),
                Text(disks.blockedReason!),
              ],
              if (disks.disks != null && disks.disks!.isEmpty) ...[
                const SizedBox(height: 8),
                const Text(
                  'The node reported no physical disks. Virtual machines or LXCs on this host do not appear here.',
                ),
              ],
              if (disks.disks != null && disks.disks!.isNotEmpty) ...[
                const SizedBox(height: 10),
                Wrap(
                  spacing: 8,
                  runSpacing: 8,
                  children: [
                    for (final disk in disks.disks!)
                      ChoiceChip(
                        key: Key('disk-option/${disk.device}'),
                        label: Text(disk.label),
                        selected: device == disk.device,
                        onSelected: (_) => _select(disk.device),
                      ),
                  ],
                ),
                const SizedBox(height: 6),
                Text(
                  'Devices come from the node’s own list. Choosing one reads that disk’s SMART now.',
                  style: Theme.of(context).textTheme.bodySmall,
                ),
              ],
            ],
          ),
        ),
        if (device != null) ...[
          const SizedBox(height: 16),
          _Report(device: device, state: smart, onRetry: () => _read(device)),
        ],
      ],
    );
  }

  /// Choosing a disk is the deliberate read: a chip tap is the one gesture
  /// that touches the host's drive. Nothing here polls.
  void _select(String device) {
    if (_device != device) setState(() => _device = device);
    _read(device);
  }

  /// One read for one device. The provider for this device has to exist before
  /// it is asked to read, and the finger that asked for it has one frame of
  /// work left.
  void _read(String device) {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      final snapshot = ref.read(liveInventoryProvider).snapshot;
      if (snapshot == null) return;
      ref
          .read(
            diskSmartProvider((
              target: DiskTarget(snapshot.connectionId, widget.node),
              device: device,
            )).notifier,
          )
          .refresh();
    });
  }
}

class _Report extends StatelessWidget {
  const _Report({
    required this.device,
    required this.state,
    required this.onRetry,
  });
  final String device;
  final DiskSmartState? state;
  final VoidCallback onRetry;
  @override
  Widget build(BuildContext context) {
    final report = state?.report;
    return CompanionPanel(
      title: 'SMART for $device',
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Wrap(
            spacing: 10,
            runSpacing: 8,
            children: [
              StatusTag(
                label: switch (report?.health) {
                  SmartHealth.passed => 'Health reported as passed',
                  SmartHealth.failing => 'Health reported as failed',
                  _ => 'Health not reported',
                },
                icon: switch (report?.health) {
                  SmartHealth.passed => Icons.check_circle_outline,
                  SmartHealth.failing => Icons.error_outline,
                  _ => Icons.help_outline,
                },
                warning: report?.health != SmartHealth.passed,
              ),
              if (report?.type != null)
                StatusTag(label: 'Type ${report!.type}', icon: Icons.memory),
              if (report != null)
                StatusTag(
                  label:
                      'Read ${report.checkedAt.toLocal().toString().split('.').first}',
                  icon: Icons.history,
                ),
            ],
          ),
          if (state == null || state!.loading) ...[
            const SizedBox(height: 12),
            const LinearProgressIndicator(),
          ],
          if (state?.failure != null) ...[
            const SizedBox(height: 12),
            Text(state!.failure!.message),
            Align(
              alignment: Alignment.centerLeft,
              child: TextButton.icon(
                key: const Key('disk-smart-retry'),
                onPressed: onRetry,
                icon: const Icon(Icons.refresh),
                label: const Text('Read this disk again'),
              ),
            ),
          ],
          if (state?.blockedReason != null) ...[
            const SizedBox(height: 12),
            Text(state!.blockedReason!),
          ],
          if (report != null) ...[
            const SizedBox(height: 12),
            if (report.attributes.isEmpty)
              const Text(
                'The node reported health without readable attribute rows for this disk.',
              )
            else
              _SmartTable(attributes: report.attributes),
            const SizedBox(height: 8),
            Text(
              'These are the drive’s own reported numbers, read once when you chose this disk. A passing word is not a guarantee: compare real errors against the drive vendor’s own thresholds.',
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ],
        ],
      ),
    );
  }
}

/// The drive's own attribute rows as a table: one row per attribute, one column
/// per number, so value, worst, threshold and raw are each named once in a
/// header instead of being repeated inside every row. Columns take the width
/// their own content needs, so a long attribute name or a 200% text scale
/// widens the table and it scrolls sideways rather than clipping a number.
class _SmartTable extends StatelessWidget {
  const _SmartTable({required this.attributes});
  final List<SmartAttribute> attributes;

  static const _columns = [
    'ID',
    'Attribute',
    'Value',
    'Worst',
    'Threshold',
    'Raw',
  ];

  /// The columns that hold numbers sit right, over their own values.
  static const _rightAligned = {0, 2, 3, 4};

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final heading = theme.textTheme.labelMedium?.copyWith(
      color: theme.colorScheme.onSurfaceVariant,
    );
    final cell = theme.textTheme.bodyMedium;
    return SingleChildScrollView(
      scrollDirection: Axis.horizontal,
      child: Table(
        defaultColumnWidth: const IntrinsicColumnWidth(),
        defaultVerticalAlignment: TableCellVerticalAlignment.top,
        border: TableBorder(
          horizontalInside: BorderSide(color: theme.colorScheme.outlineVariant),
        ),
        children: [
          TableRow(
            children: [
              for (var column = 0; column < _columns.length; column++)
                _padding(
                  Text(
                    _columns[column],
                    textAlign: _rightAligned.contains(column)
                        ? TextAlign.right
                        : TextAlign.left,
                    style: heading,
                  ),
                ),
            ],
          ),
          for (final attribute in attributes)
            TableRow(
              children: [
                _padding(
                  Text(
                    '${attribute.id}',
                    textAlign: TextAlign.right,
                    style: cell,
                  ),
                ),
                _padding(Text(attribute.name, style: cell)),
                _padding(
                  Text(
                    _number(attribute.value),
                    textAlign: TextAlign.right,
                    style: cell,
                  ),
                ),
                _padding(
                  Text(
                    _number(attribute.worst),
                    textAlign: TextAlign.right,
                    style: cell,
                  ),
                ),
                _padding(
                  Text(
                    _number(attribute.threshold),
                    textAlign: TextAlign.right,
                    style: cell,
                  ),
                ),
                _padding(
                  SelectableText(_word(attribute.raw), style: cell),
                  last: true,
                ),
              ],
            ),
        ],
      ),
    );
  }

  static String _number(int? value) => value?.toString() ?? '—';
  static String _word(String? value) =>
      value == null || value.isEmpty ? '—' : value;

  Widget _padding(Widget child, {bool last = false}) => Padding(
    padding: EdgeInsets.only(
      left: 8,
      right: last ? 0 : 16,
      top: 10,
      bottom: 10,
    ),
    child: child,
  );
}
