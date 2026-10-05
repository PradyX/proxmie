import 'dart:async';
import 'dart:convert';

import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../brief/application/guest_pins.dart' show companionPrefProvider;
import '../../brief/data/companion_pref_store.dart' show StringListPref;
import '../../companion/domain/companion_models.dart';
import '../../connections/application/live_connection_controller.dart';
import '../domain/saved_guest_filter.dart';

/// Saved filters for the active connection. Nothing is reported until this
/// connection's stored list has loaded, so another connection's presets never
/// flash through.
final guestFiltersProvider =
    NotifierProvider<GuestFiltersController, List<SavedGuestFilter>>(
      GuestFiltersController.new,
    );

class GuestFiltersController extends Notifier<List<SavedGuestFilter>> {
  static const _prefix = 'proxmie.guest.filters.v1.';

  /// Presets stay a shortlist; the UI is a chip row, not a library.
  static const _maxFilters = 20;

  String? _loadedFor;
  bool _loading = false;
  int _commits = 0;
  List<SavedGuestFilter> _reported = const [];

  @override
  List<SavedGuestFilter> build() {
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
  void _commit(List<SavedGuestFilter> filters, String connectionId) {
    _commits++;
    _reported = filters;
    _loadedFor = connectionId;
    state = filters;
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
      final filters = <SavedGuestFilter>[];
      for (final value in values) {
        try {
          final decoded = jsonDecode(value) as Object?;
          final filter = SavedGuestFilter.fromMap(decoded);
          if (filter != null) filters.add(filter);
        } on FormatException {
          continue;
        }
      }
      _commit(filters, connectionId);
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

  Future<void> add({
    required String name,
    required GuestKind? kind,
    required GuestStateFilter state,
  }) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    if (_reported.length >= _maxFilters) return;
    final filter = SavedGuestFilter.parse(
      name: name,
      kindName: kind?.name,
      stateName: state.name,
    );
    if (filter == null) return;
    await _saveAndCommit(connectionId, [..._reported, filter]);
  }

  Future<void> remove(String id) async {
    final connectionId = ref.read(liveConnectionProvider).saved?.id;
    if (connectionId == null) return;
    await _saveAndCommit(
      connectionId,
      _reported.where((filter) => filter.id != id).toList(),
    );
  }

  Future<void> _saveAndCommit(
    String connectionId,
    List<SavedGuestFilter> filters,
  ) async {
    _commit(filters, connectionId);
    try {
      await StringListPref(
        store: ref.read(companionPrefProvider),
        key: '$_prefix$connectionId',
      ).save([for (final filter in filters) jsonEncode(filter.toMap())]);
    } catch (_) {
      // In-memory list stays; persistence retries on the next change.
    }
  }
}
