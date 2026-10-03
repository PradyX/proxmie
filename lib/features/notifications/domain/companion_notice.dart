enum NoticeTone { information, success, attention }

/// A view of existing connection/inventory/journal state, never a new log.
class CompanionNotice {
  const CompanionNotice({
    required this.id,
    required this.title,
    required this.message,
    required this.tone,
    required this.route,
    required this.actionLabel,
    this.detail,
    this.checkedAt,
  });
  final String id, title, message, route, actionLabel;
  final String? detail;
  final DateTime? checkedAt;
  final NoticeTone tone;
}

class NotificationFeed {
  const NotificationFeed({
    this.attention = const [],
    this.updates = const [],
    this.loadingJournal = false,
    this.serverName,
  });
  final List<CompanionNotice> attention, updates;
  final bool loadingJournal;
  final String? serverName;
}
