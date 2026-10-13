import 'dart:convert';

/// Separate from collection preferences: enabling delivery never starts reads.
class LocalDeliveryPreferences {
  const LocalDeliveryPreferences({
    this.connectionId,
    this.enabled = false,
    this.backgroundEnabled = false,
    this.backgroundIntervalMinutes = 30,
    this.backgroundGeneration = 0,
  });
  final String? connectionId;
  final bool enabled;
  final bool backgroundEnabled;
  final int backgroundIntervalMinutes;
  final int backgroundGeneration;

  String encode() => jsonEncode({
    'schemaVersion': 2,
    'connectionId': connectionId,
    'enabled': enabled,
    'backgroundEnabled': backgroundEnabled,
    'backgroundIntervalMinutes': backgroundIntervalMinutes,
    'backgroundGeneration': backgroundGeneration,
  });

  static LocalDeliveryPreferences decode(String raw) {
    final value = jsonDecode(raw);
    if (value is! Map ||
        (value['schemaVersion'] != 1 && value['schemaVersion'] != 2) ||
        value['enabled'] is! bool ||
        (value['connectionId'] != null &&
            (value['connectionId'] is! String ||
                !RegExp(
                  r'^server-[a-f0-9]{32}$',
                ).hasMatch(value['connectionId'] as String))) ||
        (value['enabled'] == true && value['connectionId'] == null)) {
      throw const FormatException('Unsupported system alert preferences');
    }

    final bgEnabled = value['backgroundEnabled'] ?? false;
    final bgInterval = value['backgroundIntervalMinutes'] ?? 30;
    final bgGeneration = value['backgroundGeneration'] ?? 0;
    if (bgEnabled is! bool ||
        bgInterval is! int ||
        ![15, 30, 60].contains(bgInterval) ||
        bgGeneration is! int ||
        bgGeneration < 0 ||
        (bgEnabled && value['connectionId'] == null)) {
      throw const FormatException('Unsupported background preferences');
    }

    return LocalDeliveryPreferences(
      connectionId: value['connectionId'] as String?,
      enabled: value['enabled'] as bool,
      backgroundEnabled: bgEnabled,
      backgroundIntervalMinutes: bgInterval,
      backgroundGeneration: bgGeneration,
    );
  }
}

class LocalAlertLink {
  const LocalAlertLink(this.connectionId, this.eventId);
  const LocalAlertLink.preview() : connectionId = '', eventId = '';
  final String connectionId, eventId;
  bool get isPreview => connectionId.isEmpty && eventId.isEmpty;
  static LocalAlertLink? parse(Object? value) {
    if (value is Map && value.length == 1 && value['preview'] == true) {
      return const LocalAlertLink.preview();
    }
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
