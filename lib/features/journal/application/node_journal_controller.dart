import 'dart:async';

import 'package:dio/dio.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';

import '../data/journal_parser.dart';
import '../domain/journal_entry.dart';
import 'journal_filter.dart';
import 'journal_rules.dart';
import 'journal_window.dart';

/// Journal read state for one node. Missing access renders as
/// `permission`/not-monitored; it never renders as zero errors. Findings carry
/// one capped example message each; full raw lines are never retained here.
class JournalState {
  const JournalState({
    this.connectionId,
    this.node,
    this.entries = const [],
    this.findings = const [],
    this.monitored = false,
    this.permissionChecked = false,
    this.partial = false,
    this.loading = false,
    this.failure,
    this.checkedAt,
    this.oldest,
    this.newest,
    this.lastCursor,
    this.skipped = 0,
    this.capped = false,
    this.bootId,
    this.filter = const JournalViewFilter(),
  });

  final String? connectionId;
  final String? node;
  final List<JournalEntry> entries;
  final List<JournalFinding> findings;

  /// True only when the endpoint answered for this node and user.
  final bool monitored;

  /// True when the effective Sys.Syslog permission was observed for this read.
  final bool permissionChecked;
  final bool partial;
  final bool loading;
  final ConnectionFailure? failure;
  final DateTime? checkedAt;
  final DateTime? oldest;
  final DateTime? newest;
  final String? lastCursor;
  final int skipped;

  /// True when the bounded window hit its cap; the view shows a slice of the
  /// read window, not a complete history.
  final bool capped;

  /// Boot identity of the window when the source exposed one; null stays null.
  final String? bootId;

  /// Client-side view filter over the bounded entries.
  final JournalViewFilter filter;

  JournalState copyWith({
    List<JournalEntry>? entries,
    List<JournalFinding>? findings,
    bool? monitored,
    bool? permissionChecked,
    bool? partial,
    bool? loading,
    ConnectionFailure? failure,
    bool clearFailure = false,
    DateTime? checkedAt,
    DateTime? oldest,
    DateTime? newest,
    String? lastCursor,
    int? skipped,
    bool? capped,
    String? bootId,
    JournalViewFilter? filter,
  }) => JournalState(
    connectionId: connectionId,
    node: node,
    entries: entries ?? this.entries,
    findings: findings ?? this.findings,
    monitored: monitored ?? this.monitored,
    permissionChecked: permissionChecked ?? this.permissionChecked,
    partial: partial ?? this.partial,
    loading: loading ?? this.loading,
    failure: clearFailure ? null : failure ?? this.failure,
    checkedAt: checkedAt ?? this.checkedAt,
    oldest: oldest ?? this.oldest,
    newest: newest ?? this.newest,
    lastCursor: lastCursor ?? this.lastCursor,
    skipped: skipped ?? this.skipped,
    capped: capped ?? this.capped,
    bootId: bootId ?? this.bootId,
    filter: filter ?? this.filter,
  );
}

final nodeJournalProvider =
    NotifierProvider<NodeJournalController, JournalState>(
      NodeJournalController.new,
    );

class NodeJournalController extends Notifier<JournalState> {
  int _epoch = 0;
  String? _identity;
  JournalWindow _window = const JournalWindow();

  /// The state the provider reports across rebuilds. Retained separately so
  /// build() can return it without ever touching the uninitialized [state].
  JournalState _reported = const JournalState();

  /// The read window is bounded by line count, not wall-clock promises:
  /// each read takes the newest [_maxEntries] the endpoint offers, and the
  /// accumulated window caps at JournalWindow.maxEntries. A boot change
  /// resets the window instead of mixing boots.
  static const _maxEntries = 400;

  @override
  JournalState build() {
    ref.watch(liveConnectionProvider);
    ref.watch(liveInventoryProvider);
    final live = ref.read(liveConnectionProvider);
    final identity = live.saved?.id;
    if (identity != _identity) {
      _epoch++;
      _identity = identity;
      _window = const JournalWindow();
      _reported = const JournalState();
      return _reported;
    }
    return _reported;
  }

  /// The single commit path for reported state; keep build()'s copy in sync.
  void _commit(JournalState next) {
    _reported = next;
    state = next;
  }

  /// Loads the recent window for one visible node. Called explicitly from the
  /// node screen; no background polling and no second-by-second promise.
  Future<void> load(String node) async {
    final live = ref.read(liveConnectionProvider);
    final saved = live.saved;
    final verification = live.verification;
    if (saved == null || verification == null || !live.connected) return;
    final epoch = ++_epoch;
    _commit(
      JournalState(
        connectionId: saved.id,
        node: node,
        loading: true,
        monitored: _reported.monitored,
        permissionChecked: false,
      ),
    );
    bool current() =>
        epoch == _epoch &&
        ref.read(liveConnectionProvider).saved?.id == saved.id;
    try {
      final auth = await ref
          .read(liveConnectionProvider.notifier)
          .authenticationForRead(verification);
      if (!current()) return;
      final transport = ref.read(proxmoxClientProvider).transport;
      final address = ServerAddress.parse(verification.activeUrl);
      final observedPermission = await _syslogPermission(
        transport,
        address,
        auth,
        verification,
        epoch,
        node,
      );
      if (!current()) return;
      if (observedPermission != true) {
        _commit(
          JournalState(
            connectionId: saved.id,
            node: node,
            monitored: false,
            permissionChecked: true,
            checkedAt: DateTime.now().toUtc(),
            failure: const ConnectionFailure(
              ConnectionProblem.permission,
              'This sign-in cannot read the node journal. Logs are not monitored '
              'here — this is not a report of zero errors.',
            ),
          ),
        );
        return;
      }
      final query = JournalQuery(
        lastLines: _maxEntries,
        startCursor: _window.lastCursor,
      );
      final page = JournalParser.parse(
        await transport.nodeJournal(
          address,
          auth,
          verification.certificate,
          CancelToken(),
          node: node,
          query: _encodedQuery(query),
        ),
        monitored: true,
      );
      if (!current()) return;
      _window = _window.merge(page);
      final findings = classifyJournal(_window.entries);
      _commit(
        JournalState(
          connectionId: saved.id,
          node: node,
          entries: _window.entries,
          findings: findings,
          monitored: true,
          permissionChecked: true,
          partial: _window.partial,
          capped: _window.capped,
          bootId: _window.bootId,
          checkedAt: DateTime.now().toUtc(),
          oldest: _window.entries.isEmpty
              ? null
              : _window.entries.first.timestamp,
          newest: _window.entries.isEmpty
              ? null
              : _window.entries.last.timestamp,
          lastCursor: _window.lastCursor,
          skipped: page.skipped,
        ),
      );
    } on ConnectionFailure catch (failure) {
      if (!current()) return;
      final permission = failure.problem == ConnectionProblem.permission;
      _commit(
        JournalState(
          connectionId: saved.id,
          node: node,
          monitored: !permission,
          permissionChecked: permission,
          partial: true,
          checkedAt: DateTime.now().toUtc(),
          failure: failure,
        ),
      );
    } catch (_) {
      if (!current()) return;
      _commit(
        JournalState(
          connectionId: saved.id,
          node: node,
          partial: true,
          checkedAt: DateTime.now().toUtc(),
          failure: const ConnectionFailure(
            ConnectionProblem.response,
            'The journal read failed. What was read stays unknown.',
          ),
        ),
      );
    } finally {
      // The epoch guard above already invalidates stale completions.
    }
  }

  /// Observes the effective permission for this user on /nodes/{node} exactly
  /// like the backup coverage check does. Absence is honest: not monitored.
  Future<bool?> _syslogPermission(
    ProxmoxTransport transport,
    ServerAddress address,
    RequestAuthentication auth,
    ConnectionVerification verification,
    int epoch,
    String node,
  ) async {
    try {
      final permissions = await transport.backupNodePermissions(
        address,
        auth,
        verification.certificate,
        CancelToken(),
        node: node,
      );
      if (epoch != _epoch) return null;
      final exact = permissions is Map ? permissions['/nodes/$node'] : null;
      return exact is Map &&
          exact.containsKey('Sys.Syslog') &&
          [0, 1, false, true].contains(exact['Sys.Syslog']);
    } on ConnectionFailure catch (failure) {
      if (failure.problem == ConnectionProblem.permission ||
          failure.problem == ConnectionProblem.response) {
        return false;
      }
      rethrow;
    }
  }

  /// Applies a client-side view filter without touching the stored window.
  void updateFilter(JournalViewFilter filter) {
    if (filter == _reported.filter) return;
    _commit(_reported.copyWith(filter: filter));
  }

  /// Clears the accumulated window; the next load reads fresh. Explicit
  /// catch-up stays user-driven; nothing resumes automatically.
  void resetWindow() {
    _window = const JournalWindow();
    _commit(
      JournalState(
        connectionId: _reported.connectionId,
        node: _reported.node,
        monitored: _reported.monitored,
        permissionChecked: _reported.permissionChecked,
      ),
    );
  }

  static String _encodedQuery(JournalQuery query) {
    return query
        .toQueryParameters()
        .entries
        .map(
          (entry) =>
              '${Uri.encodeQueryComponent(entry.key)}='
              '${Uri.encodeQueryComponent(entry.value)}',
        )
        .join('&');
  }
}
