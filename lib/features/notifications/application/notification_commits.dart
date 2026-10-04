import 'dart:async';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../domain/notification_history.dart';

/// Publishes only newly persisted events. Loading history never emits alerts.
final notificationCommitsProvider =
    Provider<StreamController<List<NoticeEvent>>>((ref) {
      final stream = StreamController<List<NoticeEvent>>.broadcast(sync: true);
      ref.onDispose(stream.close);
      return stream;
    });
