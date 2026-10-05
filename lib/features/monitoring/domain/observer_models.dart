/// Configuration for reading a self-hosted observer's status. The token is
/// stored in secure storage and only ever sent to the observer's own URL.
class ObserverConfig {
  const ObserverConfig({required this.url, required this.token});

  final String url;
  final String token;

  Map<String, Object?> toMap() => {'url': url, 'token': token};

  static ObserverConfig? fromMap(Object? value) {
    if (value is! Map) return null;
    return parse(url: value['url'], token: value['token']);
  }

  /// Accepts an http(s) URL with a real host (raw LAN addresses included) and
  /// a token of at least 16 characters — the observer refuses shorter ones.
  static ObserverConfig? parse({required Object? url, required Object? token}) {
    if (url is! String || token is! String) return null;
    final trimmed = url.trim();
    if (trimmed.length > 300 ||
        trimmed.contains(' ') ||
        _control.hasMatch(trimmed)) {
      return null;
    }
    final uri = Uri.tryParse(trimmed);
    if (uri == null ||
        (uri.scheme != 'https' && uri.scheme != 'http') ||
        uri.host.isEmpty ||
        !uri.host.contains('.')) {
      return null;
    }
    final cleanToken = token.trim();
    if (cleanToken.length < 16 ||
        cleanToken.length > 200 ||
        _control.hasMatch(cleanToken)) {
      return null;
    }
    return ObserverConfig(url: trimmed, token: cleanToken);
  }

  /// The observer always answers on `/status`, whether the user pasted the
  /// bare host or the full endpoint.
  Uri get statusUri {
    final base = Uri.parse(url);
    if (base.path.endsWith('/status')) return base;
    final path = base.path.endsWith('/')
        ? '${base.path}status'
        : '${base.path}/status';
    return base.replace(path: path);
  }

  String get host => Uri.parse(url).host;

  static final _control = RegExp(r'[\x00-\x1f\x7f]');
}

/// A node the observer could not read. Kept as an explicit coverage gap.
class ObserverNodeProblem {
  const ObserverNodeProblem({required this.node, required this.error});

  final String node;
  final String error;

  static ObserverNodeProblem? fromMap(Object? value) {
    if (value is! Map) return null;
    final node = value['node'];
    final error = value['error'];
    if (node is! String || node.isEmpty || node.length > 80) return null;
    if (error is! String) return null;
    return ObserverNodeProblem(
      node: node,
      error: error.substring(0, error.length > 200 ? 200 : error.length),
    );
  }
}

class ObserverEvent {
  const ObserverEvent({required this.message, this.at});

  final String message;
  final DateTime? at;

  static ObserverEvent? fromMap(Object? value) {
    if (value is! Map) return null;
    final message = value['message'];
    if (message is! String || message.isEmpty || message.length > 300) {
      return null;
    }
    final at = value['at'];
    return ObserverEvent(
      message: message,
      at: at is String ? DateTime.tryParse(at)?.toLocal() : null,
    );
  }
}

/// One parsed /status reply. Structure-level problems reject the whole reply;
/// an unreadable optional field is reported as unknown, never invented.
class ObserverStatus {
  const ObserverStatus({
    required this.healthy,
    this.lastPollAt,
    this.lastSuccessAt,
    this.lastError,
    this.consecutiveFailures = 0,
    this.nodes = const [],
    this.uncoveredNodes = const [],
    this.pendingDeliveries = 0,
    this.recentEvents = const [],
    this.version,
  });

  final bool healthy;
  final DateTime? lastPollAt;
  final DateTime? lastSuccessAt;
  final String? lastError;
  final int consecutiveFailures;
  final List<String> nodes;
  final List<ObserverNodeProblem> uncoveredNodes;
  final int pendingDeliveries;
  final List<ObserverEvent> recentEvents;
  final String? version;

  bool get coversEveryNode => uncoveredNodes.isEmpty;

  static ObserverStatus? fromMap(Object? value) {
    if (value is! Map) return null;
    final healthy = value['healthy'];
    if (healthy is! bool) return null;
    final nodes = <String>[];
    final rawNodes = value['nodes'];
    if (rawNodes is! List) return null;
    for (final node in rawNodes) {
      if (node is! String || node.isEmpty || node.length > 80) return null;
      nodes.add(node);
    }
    final uncovered = <ObserverNodeProblem>[];
    final rawUncovered = value['uncovered_nodes'];
    if (rawUncovered is! List) return null;
    for (final problem in rawUncovered) {
      final parsed = ObserverNodeProblem.fromMap(problem);
      if (parsed == null) return null;
      uncovered.add(parsed);
    }
    final events = <ObserverEvent>[];
    final rawEvents = value['recent_events'];
    if (rawEvents is! List) return null;
    for (final event in rawEvents) {
      // Informational: a malformed event is skipped, never shown as-is.
      final parsed = ObserverEvent.fromMap(event);
      if (parsed != null) events.add(parsed);
    }
    final failures = value['consecutive_failures'];
    final pending = value['pending_deliveries'];
    final error = value['last_error'];
    final version = value['version'];
    return ObserverStatus(
      healthy: healthy,
      lastPollAt: _date(value['last_poll_at']),
      lastSuccessAt: _date(value['last_success_at']),
      lastError: error is String && error.isNotEmpty ? error : null,
      consecutiveFailures: failures is int && failures >= 0 ? failures : 0,
      nodes: nodes,
      uncoveredNodes: uncovered,
      pendingDeliveries: pending is int && pending >= 0 ? pending : 0,
      recentEvents: events,
      version: version is String ? version : null,
    );
  }

  static DateTime? _date(Object? value) =>
      value is String ? DateTime.tryParse(value)?.toLocal() : null;
}
