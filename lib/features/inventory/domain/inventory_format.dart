import 'live_inventory.dart';

/// Shared, unit-aware formatting for inventory values. Missing data is said to
/// be unavailable; it is never rendered as zero.
String percent(double? value) =>
    value == null ? 'Unavailable' : '${(value * 100).toStringAsFixed(1)}%';

String bytes(int? value) {
  if (value == null) return 'Unavailable';
  if (value < 1024) return '$value B';
  const units = ['KiB', 'MiB', 'GiB', 'TiB', 'PiB'];
  var amount = value / 1024;
  var unit = 0;
  while (amount >= 1024 && unit < units.length - 1) {
    amount /= 1024;
    unit++;
  }
  return '${amount.toStringAsFixed(1)} ${units[unit]}';
}

String uptime(int? seconds) {
  if (seconds == null) return 'Unavailable';
  final days = seconds ~/ 86400,
      hours = seconds % 86400 ~/ 3600,
      minutes = seconds % 3600 ~/ 60;
  return '${days > 0 ? '${days}d ' : ''}${hours}h ${minutes}m';
}

String memory(ResourceMetrics metrics) =>
    metrics.memory == null || metrics.maxMemory == null
    ? 'Unavailable'
    : '${bytes(metrics.memory)} / ${bytes(metrics.maxMemory)}';
