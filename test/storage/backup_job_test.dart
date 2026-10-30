import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/presentation/companion_controller.dart';
import 'package:proxmie/features/connections/application/live_connection_controller.dart';
import 'package:proxmie/features/connections/data/proxmox_client.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/inventory/application/live_inventory_controller.dart';
import 'package:proxmie/features/storage/application/backup_jobs_controller.dart';
import 'package:proxmie/features/storage/data/backup_job_parser.dart';
import 'package:proxmie/features/storage/domain/backup_job.dart';
import '../connections/helpers.dart';

Map<String, Object?> jobRow({
  bool enabled = true,
  Object? schedule = '04:30',
  String storage = 'backup-store',
  String? node = 'alpha',
  Object? prune = 'keep-last=4,keep-daily=7',
  Object? vmid = '100,101',
  Object? all,
  Object? exclude,
  Object? pool,
  Object? nextRun = 1790000000,
  String? script,
  String? timezone,
}) => {
  'id': 'backup-9f2',
  'enabled': enabled ? 1 : 0,
  if (schedule != null) 'schedule': schedule,
  'storage': storage,
  'node': node,
  'prune-backups': prune,
  'vmid': vmid,
  'all': all,
  'exclude': exclude,
  'pool': pool,
  'next-run': nextRun,
  if (script != null) 'script': script,
  if (timezone != null) 'timezone': timezone,
  'mode': 'snapshot',
  'compress': 'zstd',
};

void main() {
  group('backup job parsing', () {
    test('selection keeps explicit, all and pool meanings separate', () {
      expect(
        BackupJobParser.parse(
          jobRow(),
          id: 'backup-9f2',
          fallbackSchedule: null,
        ).selection,
        JobSelection.explicit,
      );
      expect(
        BackupJobParser.parse(
          jobRow(all: 1, vmid: null, exclude: '103'),
          id: 'backup-9f2',
          fallbackSchedule: null,
        ).selection,
        JobSelection.all,
      );
      final pool = BackupJobParser.parse(
        jobRow(pool: 'Staging', vmid: null),
        id: 'backup-9f2',
        fallbackSchedule: null,
      );
      expect(pool.selection, JobSelection.pool);
      expect(pool.covers(100), false);
    });
    test('exclusions are honoured for both explicit and all-guest jobs', () {
      final explicit = BackupJobParser.parse(
        jobRow(vmid: '100,101', exclude: '101'),
        id: 'backup-9f2',
        fallbackSchedule: null,
      );
      expect(explicit.covers(100), true);
      expect(explicit.covers(101), false);
      expect(explicit.coveredIds, [100]);
      final all = BackupJobParser.parse(
        jobRow(all: 1, vmid: null, exclude: '100,250'),
        id: 'backup-9f2',
        fallbackSchedule: null,
      );
      expect(all.covers(100), false);
      expect(all.covers(999), true);
    });
    test('retention parses, preserves unknown forms and never defaults', () {
      final parsed = BackupJobParser.retention('keep-last=4,keep-daily=7');
      expect(parsed.unsupported, false);
      expect(parsed.retention.keepLast, 4);
      expect(parsed.retention.keepDaily, 7);
      expect(parsed.retention.label, 'last 4, daily 7');
      expect(
        BackupJobParser.retention(null).retention.label,
        'Storage default (no job override)',
      );
      expect(
        BackupJobParser.retention('keep-all=1').retention.label,
        'Keep all',
      );
      for (final value in [
        'keep-last=4,future-key=2',
        'keep-last=four',
        'keep-last=4,',
        42,
      ]) {
        expect(
          BackupJobParser.retention(value).unsupported,
          value == 'keep-last=4,' ? false : true,
          reason: '$value',
        );
      }
      expect(
        BackupJobParser.parse(
          jobRow(prune: 'unknown-form'),
          id: 'backup-9f2',
          fallbackSchedule: null,
        ).retentionUnsupported,
        true,
      );
    });
    test('a root-only script keeps a job visible but not editable', () {
      final job = BackupJobParser.parse(
        jobRow(script: '/root/hook.sh'),
        id: 'backup-9f2',
        fallbackSchedule: null,
      );
      expect(job.editBlocked, true);
      final clean = BackupJobParser.parse(
        jobRow(),
        id: 'backup-9f2',
        fallbackSchedule: null,
      );
      expect(clean.editBlocked, false);
    });
    test('identity, storage and malformed rows are handled honestly', () {
      expect(
        () => BackupJobParser.parse(
          jobRow(),
          id: 'backup-other',
          fallbackSchedule: null,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(
        () => BackupJobParser.parse(
          jobRow(storage: 'bad storage'),
          id: 'backup-9f2',
          fallbackSchedule: null,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(
        () => BackupJobParser.parse(
          jobRow(schedule: null, nextRun: null),
          id: 'backup-9f2',
          fallbackSchedule: null,
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      final jobs = BackupJobParser.jobs([
        jobRow(),
        'row',
        {...jobRow(), 'id': 'bad id'},
        {...jobRow(), 'id': 'backup-9f3', 'storage': null},
        {...jobRow(), 'id': 'backup-9f4'},
      ]);
      expect(jobs.map((j) => j.id), ['backup-9f2', 'backup-9f4']);
    });
    test('the raw calendar expression is explained, never rewritten', () {
      expect(BackupJobParser.explain('04:30'), 'Every day at 04:30');
      expect(
        BackupJobParser.explain('mon..fri 02:30'),
        'Every Mon–Fri at 02:30',
      );
      expect(BackupJobParser.explain('mon 23:05'), 'Every Mon at 23:05');
      expect(
        BackupJobParser.explain('sat *-*-* 04:00'),
        'Custom Proxmox calendar expression, kept exactly as stored',
      );
      expect(
        BackupJobParser.parse(
          jobRow(schedule: 'sat *-*-* 04:00'),
          id: 'backup-9f2',
          fallbackSchedule: null,
        ).schedule,
        'sat *-*-* 04:00',
      );
    });
    test('next-run and timezone are shown exactly as returned', () {
      final job = BackupJobParser.parse(
        jobRow(nextRun: 1790000000, timezone: 'Europe/Berlin'),
        id: 'backup-9f2',
        fallbackSchedule: null,
      );
      expect(job.nextRun, isNotNull);
      expect(job.nextRunTimezone, 'Europe/Berlin');
      expect(
        BackupJobParser.parse(
          jobRow(nextRun: null),
          id: 'backup-9f2',
          fallbackSchedule: null,
        ).nextRun,
        null,
      );
    });
  });

  group('backup job editor', () {
    late ProviderContainer container;
    late FixtureTransport transport;
    final lease = Object();
    const id = 'backup-9f2';
    BackupJobEditor editor() =>
        container.read(backupJobEditorProvider(id).notifier);

    Future<void> boot(
      WidgetTester tester, {
      Object? job,
      Object? readBack,
    }) async {
      transport = FixtureTransport();
      transport.response = {
        'version': {'version': '9.2.3', 'release': '9.2'},
        'permissions': {
          '/': {'Sys.Audit': 1, 'Sys.Modify': 1},
        },
      };
      transport.backupJobValue = job ?? jobRow();
      container = ProviderContainer(
        overrides: [
          liveConnectionsSupportedProvider.overrideWithValue(true),
          connectionStoreProvider.overrideWithValue(
            MemoryConnectionStore()
              ..saved = fixtureConnection()
              ..token = fixtureToken(),
          ),
          proxmoxClientProvider.overrideWithValue(ProxmoxClient(transport)),
          inventoryClockProvider.overrideWithValue(tester.binding.clock.now),
          inventoryRefreshPolicyProvider.overrideWithValue(
            const RefreshPolicy(
              interval: Duration(seconds: 30),
              freshFor: Duration(days: 1),
            ),
          ),
        ],
      );
      await container.read(liveConnectionProvider.notifier).restore();
      container.read(companionProvider);
      container.read(liveInventoryProvider);
      container.listen(backupJobEditorProvider(id), (_, _) {});
      container.listen(backupJobsProvider, (_, _) {});
      await tester.pump();
      editor().setVisible(lease, true);
      await tester.pump();
      await tester.pump();
      if (readBack != null) transport.backupJobValue = readBack;
    }

    void check(
      String name,
      Future<void> Function(WidgetTester) body, {
      Object? job,
      Object? readBack,
    }) => testWidgets(name, (tester) async {
      try {
        await boot(tester, job: job, readBack: readBack);
        await body(tester);
      } finally {
        container.dispose();
        await tester.pump();
      }
    });

    check('loading a job offers no change and therefore no save', (
      tester,
    ) async {
      final state = container.read(backupJobEditorProvider(id));
      expect(state.job, isNotNull);
      expect(editor().changedFields(), isEmpty);
      expect(state.canSave, false);
    });

    check('only real differences produce a changed-fields payload', (
      tester,
    ) async {
      editor().update((draft) {
        draft.schedule = 'mon..fri 04:30';
        draft.retention = const JobRetention(keepLast: 7);
      });
      final body = editor().changedFields();
      expect(body.keys.toSet(), {'schedule', 'prune-backups'});
      expect(body['schedule'], 'mon..fri 04:30');
      expect(body['prune-backups'], 'keep-last=7');
      // Untouched fields are never sent, so they cannot be reset.
      expect(body.containsKey('storage'), false);
      expect(body.containsKey('mode'), false);
      expect(body.containsKey('enabled'), false);
    });

    check('switching to all guests deletes the explicit id list', (
      tester,
    ) async {
      editor().update((draft) => draft.selection = JobSelection.all);
      final body = editor().changedFields();
      expect(body['all'], 1);
      expect(body['delete'], 'vmid');
      expect(body.containsKey('vmid'), false);
    });

    check('disabling warns about consequences and sends only that field', (
      tester,
    ) async {
      editor().update((draft) => draft.enabled = false);
      expect(editor().changedFields(), {'enabled': 0});
    });

    check('a save confirms by exact readback, not by the write response', (
      tester,
    ) async {
      transport.backupJobValue = jobRow(schedule: 'mon..fri 04:30');
      editor().update((draft) => draft.schedule = 'mon..fri 04:30');
      await editor().save();
      expect(transport.jobUpdateCalls, 1);
      expect(transport.lastJobUpdateBody, {'schedule': 'mon..fri 04:30'});
      final state = container.read(backupJobEditorProvider(id));
      expect(state.readBack, true);
      expect(state.message, contains('read back'));
      expect(state.message, contains('not that a backup has run'));
    });

    check('a readback that disagrees stays honest and is never resent', (
      tester,
    ) async {
      editor().update((draft) => draft.schedule = 'mon..fri 04:30');
      transport.backupJobValue = jobRow(schedule: '22:00');
      await editor().save();
      expect(transport.jobUpdateCalls, 1);
      final state = container.read(backupJobEditorProvider(id));
      expect(state.readBack, false);
      expect(state.message, contains('does not match'));
      expect(state.job!.schedule, '22:00');
    });

    check('an unconfirmed save reports uncertainty without a second PUT', (
      tester,
    ) async {
      editor().update((draft) => draft.schedule = 'mon..fri 04:30');
      transport.createFailure = const ConnectionFailure(
        ConnectionProblem.unreachable,
        'Synthetic unreachable.',
      );
      await editor().save();
      expect(transport.jobUpdateCalls, 1);
      expect(
        container.read(backupJobEditorProvider(id)).message,
        contains('will not resend'),
      );
    });

    check('an unsupported retention form is never rewritten', (tester) async {
      editor().update((draft) {
        draft.schedule = '02:30';
        draft.retention = const JobRetention(keepLast: 99);
      });
      final body = editor().changedFields();
      expect(body.containsKey('prune-backups'), false);
      expect(body['schedule'], '02:30');
    }, job: jobRow(prune: 'unknown-form'));

    check('losing visibility disarms editing instead of saving later', (
      tester,
    ) async {
      editor().update((draft) => draft.schedule = '02:30');
      editor().setVisible(lease, false);
      final state = container.read(backupJobEditorProvider(id));
      expect(state.canSave, false);
      await editor().save();
      expect(transport.jobUpdateCalls, 0);
    });
  });
}
