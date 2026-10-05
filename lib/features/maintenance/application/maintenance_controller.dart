import 'dart:async';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../brief/application/guest_pins.dart' show companionPrefProvider;
import '../../brief/data/companion_pref_store.dart' show StringListPref;
import '../../connections/application/live_connection_controller.dart';
import '../domain/maintenance_window.dart';

/// Maintenance windows for the active connection. Nothing is reported until
/// this connection's stored list has loaded.
final maintenanceProvider =
    NotifierProvider<MaintenanceController, List<MaintenanceWindow>>(
      MaintenanceController.new,
    );

class MaintenanceController extends Notifier<List<MaintenanceWindow>> {
  static const _prefix = 'proxmie.maintenance.v1.';
  static const _maxWindows = 5;

  String? _loadedFor;
  bool _loading = false;
  int _commits = 0;
  List<MaintenanceWindow> _reported = const [];

  @override
  List<MaintenanceWindow> build() {
    final identity = ref.watch(liveConnectionProvider).saved?.id;
    if (identity == null) {
      _loadedFor = null;
      _reported = const [];
      return const [];
    }
    if (_loadedFor == identity) return _reported;
    if (!_loading) {
      _loading = true;
      unawaited(_load(identity));
    }
    return const [];
  }

  /// The single commit path for reported state; keep build()'s copy in sync.
  void _commit(List<MaintenanceWindow> windows, String connectionId) {
    _commits++;
    _reported = windows;
    _loadedFor = connectionId;
    state = windows;
  }

  Future<void> _load(String connectionId) async {
    final commitsBefore = _commits;
    try {
      final values = await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).load();
      if (ref.read(liveConnectionProvider).saved?.id != connectionId) return;
      // A user action that committed while this read was in flight wins;
      // the older stored value must not clobber it.
      if (_commits != commitsBefore) return;
      final windows = <MaintenanceWindow>[];
      for (final value in values) {
        try {
          final decoded = jsonDecode(value) as Object?;
          final window = MaintenanceWindow.fromMap(decoded);
          if (window != null) windows.add(window);
        } on FormatException {
          continue;
        }
      }
      _commit(windows, connectionId);
    } catch (_) {
      // Access or decode failed: start from an empty list rather than
      // guessing. The raw stored value is left untouched for later recovery.
      if (ref.read(liveConnectionProvider).saved?.id == connectionId &&
          _commits == commitsBefore) {
        _commit(const [], connectionId);
      }
    } finally {
      _loading = false;
    }
  }

  /// Adds a window. An expiry that is not in the future is refused, and a
  /// title that cannot identify the window is refused — nothing is guessed.
  Future<bool> add({
    required String title,
    String? note,
    DateTime? startsAt,
    required DateTime expiresAt,
    List<String> steps = const [],
  }) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return false;
    if (_reported.length >= _maxWindows) return false;
    final window = MaintenanceWindow.parse(
      title: title,
      note: note,
      startsAt: startsAt,
      expiresAt: expiresAt,
      now: DateTime.now(),
      steps: steps,
    );
    if (window == null) return false;
    await _saveAndCommit(connectionId, [..._reported, window]);
    return true;
  }

  Future<void> remove(String id) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    await _saveAndCommit(
      connectionId,
      _reported.where((window) => window.id != id).toList(),
    );
  }

  /// Flips one recovery step. Works on expired windows too: the checklist is
  /// how a window closes out, not a claim that maintenance is still running.
  Future<void> toggleStep(String windowId, String stepId) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    final next = <MaintenanceWindow>[];
    var changed = false;
    for (final window in _reported) {
      if (window.id != windowId) {
        next.add(window);
        continue;
      }
      changed = true;
      next.add(
        window.copyWith(
          steps: [
            for (final step in window.steps)
              step.id == stepId ? step.copyWith(done: !step.done) : step,
          ],
        ),
      );
    }
    if (!changed) return;
    await _saveAndCommit(connectionId, next);
  }

  Future<void> _saveAndCommit(
    String connectionId,
    List<MaintenanceWindow> windows,
  ) async {
    _commit(windows, connectionId);
    try {
      await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).save([for (final window in windows) jsonEncode(window.toMap())]);
    } catch (_) {
      // In-memory list stays; persistence retries on the next change.
    }
  }
}
