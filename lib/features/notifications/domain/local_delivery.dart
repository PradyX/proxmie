import 'dart:convert';

/// Separate from collection preferences: enabling delivery never starts reads.
class LocalDeliveryPreferences {
  const LocalDeliveryPreferences({this.connectionId, this.enabled = false});
  final String? connectionId;
  final bool enabled;
  String encode() => jsonEncode({
    'schemaVersion': 1,
    'connectionId': connectionId,
    'enabled': enabled,
  });
  static LocalDeliveryPreferences decode(String raw) {
    final value = jsonDecode(raw);
    if (value is! Map ||
        value['schemaVersion'] != 1 ||
        value['enabled'] is! bool ||
        (value['connectionId'] != null &&
            (value['connectionId'] is! String ||
                !RegExp(
                  r'^server-[a-f0-9]{32}$',
                ).hasMatch(value['connectionId'] as String))) ||
        (value['enabled'] == true && value['connectionId'] == null)) {
      throw const FormatException('Unsupported system alert preferences');
    }
    return LocalDeliveryPreferences(
      connectionId: value['connectionId'] as String?,
      enabled: value['enabled'] as bool,
    );
  }
}

class LocalAlertLink {
  const LocalAlertLink(this.connectionId, this.eventId);
  final String connectionId, eventId;
  static LocalAlertLink? parse(Object? value) {
    if (value is! Map ||
        value['connectionId'] is! String ||
        value['eventId'] is! String) {
      return null;
    }
    final connection = value['connectionId'] as String;
    final event = value['eventId'] as String;
    if (!RegExp(r'^server-[a-f0-9]{32}$').hasMatch(connection) ||
        !RegExp(r'^event-[a-f0-9]{64}$').hasMatch(event)) {
      return null;
    }
    return LocalAlertLink(connection, event);
  }
}
