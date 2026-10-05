import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/journal/application/journal_filter.dart';
import 'package:proxmie/features/journal/application/journal_rules.dart';
import 'package:proxmie/features/journal/application/journal_window.dart';
import 'package:proxmie/features/journal/data/journal_parser.dart';
import 'package:proxmie/features/journal/domain/journal_entry.dart';

void main() {
  group('journal parser', () {
    test('parses text lines, structured rows and plain strings', () {
      final page = JournalParser.parse([
        {'n': 1, 't': 'Oct 05 10:00:00 pve1 kernel: oom-kill'},
        {
          'timestamp': 1791676800,
          'priority': 3,
          'message': 'pved: worker 123 finished',
          'cursor': 'c1',
          'syslog_identifier': 'pved',
        },
        'plain line with no structure',
      ], monitored: true);
      expect(page.monitored, isTrue);
      expect(page.entries, hasLength(3));
      expect(page.skipped, 0);
      expect(page.entries[0].severity, JournalSeverity.unknown);
      expect(page.entries[1].severity, JournalSeverity.error);
      expect(page.entries[1].identifier, 'pved');
      expect(page.entries[1].cursor, 'c1');
      expect(page.lastCursor, 'c1');
      expect(page.oldest, isNotNull);
      expect(page.newest, isNotNull);
      // The plain line has no readable timestamp: the page stays honest.
      expect(page.partial, isTrue);
    });

    test('strips control characters and caps messages', () {
      final page = JournalParser.parse([
        'user\talice\x1b[31m logged from 10.0.0.9${'x' * 3000}',
      ], monitored: true);
      expect(page.entries, hasLength(1));
      expect(page.entries.single.message.contains('\x1b'), isFalse);
      expect(page.entries.single.message.contains('\t'), isFalse);
      expect(
        page.entries.single.message.length,
        lessThanOrEqualTo(JournalParser.maxMessage),
      );
    });

    test('counts malformed rows instead of surfacing them', () {
      final page = JournalParser.parse([
        {'n': 2, 't': ''},
        {'unexpected': 1},
        42,
        {'n': 3, 't': 'valid entry'},
      ], monitored: true);
      expect(page.entries, hasLength(1));
      expect(page.skipped, 3);
      expect(page.partial, isTrue);
    });

    test('rejects non-list payloads as unknown rather than empty', () {
      expect(
        () => JournalParser.parse({'unexpected': 'map'}, monitored: true),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(
        () => JournalParser.parse('not json at all', monitored: true),
        throwsA(isA<ConnectionFailure>()),
      );
    });

    test('unmonitored reads never pretend to be empty', () {
      final page = JournalParser.parse(const <Object>[], monitored: false);
      expect(page.monitored, isFalse);
      expect(page.partial, isTrue);
      expect(page.entries, isEmpty);
    });

    test('timestamps outside sane bounds stay null and mark partial', () {
      final page = JournalParser.parse([
        {'timestamp': 1, 'priority': 4, 'message': 'too old'},
        {'timestamp': 99999999999, 'priority': 4, 'message': 'too new'},
      ], monitored: true);
      expect(page.entries, hasLength(2));
      expect(page.entries[0].timestamp, isNull);
      expect(page.entries[1].timestamp, isNull);
      expect(page.partial, isTrue);
    });
  });

  group('journal query', () {
    test('bounds are enforced before transport', () {
      final query = JournalQuery(lastLines: 99999);
      expect(
        query.toQueryParameters()['lastentries'],
        '${JournalQuery.maxLines}',
      );
    });

    test('cursor and since render as bounded query parameters', () {
      final query = JournalQuery(
        lastLines: 400,
        since: DateTime.fromMillisecondsSinceEpoch(
          1791676800 * 1000,
          isUtc: true,
        ),
        startCursor: 'c9',
      );
      final parameters = query.toQueryParameters();
      expect(parameters['lastentries'], '400');
      expect(parameters['since'], '1791676800');
      expect(parameters['startcursor'], 'c9');
    });
  });

  group('reviewed rules', () {
    JournalEntry entry(
      String message, {
      int priority = 3,
      bool kernel = false,
      String? unit,
      String? identifier,
      DateTime? at,
    }) => JournalEntry(
      timestamp: at,
      cursor: null,
      message: message,
      severity: JournalSeverity.fromPriority(priority),
      unit: unit,
      identifier: identifier,
      kernel: kernel,
    );

    test('OOM kill evidence from the kernel classifies as oom', () {
      final findings = classifyJournal([
        entry(
          'Out of memory: Killed process 2211 (java) total-vm:8192000kB',
          kernel: true,
          at: DateTime.utc(2026, 10, 5, 9),
        ),
      ]);
      expect(findings, hasLength(1));
      expect(findings.single.kind, 'oom');
      expect(findings.single.count, 1);
    });

    test('storage I/O and ZFS faults classify with their rule', () {
      final findings = classifyJournal([
        entry('sd 2:0:0:0: [sda] tag#12 FAILED Result: medium error'),
        entry('ZFS pool tank is degraded', priority: 4),
      ]);
      expect(findings.map((f) => f.kind), containsAll(['io', 'filesystem']));
    });

    test('repeated service failures group into one low-noise finding', () {
      final findings = classifyJournal([
        entry('pveproxy failed with result exit-code', unit: 'pveproxy'),
        entry('pveproxy failed with result exit-code', unit: 'pveproxy'),
        entry(
          'pveproxy failed with result exit-code',
          unit: 'pveproxy',
          at: DateTime.utc(2026, 10, 5, 8),
        ),
      ]);
      expect(findings, hasLength(1));
      expect(findings.single.count, 3);
      expect(findings.single.kind, 'service');
    });

    test('same template with different numbers groups together', () {
      final findings = classifyJournal([
        entry('nvme0n1: I/O error, dev 259:0 sector 1000'),
        entry('nvme0n1: I/O error, dev 259:0 sector 2000'),
      ]);
      expect(findings, hasLength(1));
      expect(findings.single.count, 2);
    });

    test('problem-severity entries without a rule stay visible as severe', () {
      final findings = classifyJournal([
        entry('some unreviewed component misbehaved', priority: 2),
      ]);
      expect(findings, hasLength(1));
      expect(findings.single.kind, 'severe');
    });

    test('informational traffic produces no findings and no clean claim', () {
      final findings = classifyJournal([
        entry('pved: worker 44 finished', priority: 6),
        entry('systemd: reached target graphical', priority: 6),
      ]);
      expect(findings, isEmpty);
    });

    test('unknown severity never counts as a problem', () {
      final findings = classifyJournal([
        entry('text without priority', priority: 99),
      ]);
      expect(findings, isEmpty);
    });
  });

  group('kernel observations', () {
    test('plain text lines with a kernel prefix are observed as kernel', () {
      final page = JournalParser.parse([
        'Oct 05 10:00:00 pve1 kernel: oom-kill: killing process 2211',
        'pve1 kernel: nvme0n1: I/O error',
        'Oct 05 10:00:01 pve1 pved[123]: worker finished',
      ], monitored: true);
      expect(page.entries[0].kernel, isTrue);
      expect(page.entries[1].kernel, isTrue);
      expect(page.entries[2].kernel, isFalse);
    });

    test('structured rows keep explicit kernel identity when present', () {
      final page = JournalParser.parse([
        {
          'timestamp': 1791676800,
          'priority': 3,
          'message': 'Out of memory: Killed process 2211 (java)',
          'syslog_identifier': 'kernel',
        },
      ], monitored: true);
      expect(page.entries.single.kernel, isTrue);
    });
  });

  group('view filter', () {
    final base = DateTime.utc(2026, 10, 5, 9);
    JournalEntry entry(
      String message, {
      int priority = 6,
      bool kernel = false,
      String? unit,
    }) => JournalEntry(
      timestamp: base,
      cursor: null,
      message: message,
      severity: JournalSeverity.fromPriority(priority),
      unit: unit,
      kernel: kernel,
    );

    test('severity bands never admit unknown as clean-passing', () {
      const filter = JournalViewFilter(
        severity: JournalSeverityFilter.errorsAndUp,
      );
      expect(
        filter.matches(
          JournalEntry(
            timestamp: base,
            cursor: null,
            message: 'mystery severity',
            severity: JournalSeverity.unknown,
          ),
        ),
        isFalse,
      );
      expect(filter.matches(entry('real error', priority: 3)), isTrue);
      expect(filter.matches(entry('only info', priority: 6)), isFalse);
    });

    test('source filter separates kernel from service rows', () {
      const kernelOnly = JournalViewFilter(source: JournalSourceFilter.kernel);
      const servicesOnly = JournalViewFilter(
        source: JournalSourceFilter.services,
      );
      final kernelEntry = entry('kernel: oom-kill', kernel: true);
      final serviceEntry = entry('pveproxy failed', unit: 'pveproxy');
      expect(kernelOnly.matches(kernelEntry), isTrue);
      expect(kernelOnly.matches(serviceEntry), isFalse);
      expect(servicesOnly.matches(serviceEntry), isTrue);
      expect(servicesOnly.matches(kernelEntry), isFalse);
    });

    test('search is case-insensitive over message and source label', () {
      final filter = const JournalViewFilter().withSearch('PVEPROXY');
      expect(
        filter.matches(
          JournalEntry(
            timestamp: base,
            cursor: null,
            message: 'restart scheduled',
            severity: JournalSeverity.informational,
            unit: 'pveproxy',
          ),
        ),
        isTrue,
      );
      expect(filter.matches(entry('PVEProxy mention in text')), isTrue);
      expect(filter.matches(entry('unrelated text')), isFalse);
    });
  });

  group('bounded window', () {
    test('merge dedupes by cursor and keeps oldest-first order', () {
      const window = JournalWindow();
      final first = window.merge(
        JournalParser.parse([
          {'timestamp': 1791676800, 'message': 'b', 'cursor': 'c2'},
          {'timestamp': 1791676740, 'message': 'a', 'cursor': 'c1'},
        ], monitored: true),
      );
      final second = first.merge(
        JournalParser.parse([
          {'timestamp': 1791676860, 'message': 'd', 'cursor': 'c4'},
          {'timestamp': 1791676800, 'message': 'b', 'cursor': 'c2'},
          {'timestamp': 1791676820, 'message': 'c', 'cursor': 'c3'},
        ], monitored: true),
      );
      expect(second.entries.map((e) => e.message).toList(), [
        'a',
        'b',
        'c',
        'd',
      ]);
      expect(second.lastCursor, 'c4');
      expect(second.partial, isFalse);
    });

    test('a boot change replaces the window instead of mixing boots', () {
      final first = const JournalWindow().merge(
        JournalParser.parse([
          {
            'timestamp': 1791676800,
            'message': 'before reboot',
            'cursor': 'c1',
            'boot': 'boot-a',
          },
        ], monitored: true),
      );
      final second = first.merge(
        JournalParser.parse([
          {
            'timestamp': 1791677000,
            'message': 'after reboot',
            'cursor': 'c2',
            'boot': 'boot-b',
          },
        ], monitored: true),
      );
      expect(second.entries, hasLength(1));
      expect(second.entries.single.message, 'after reboot');
      expect(second.bootId, 'boot-b');
    });

    test('the window stays capped and reports capped honestly', () {
      var window = const JournalWindow();
      for (var batch = 0; batch < 3; batch++) {
        final rows = [
          for (var i = 0; i < 300; i++)
            {
              'timestamp': 1791676800 + batch * 1000 + i,
              'message': 'line $batch-$i',
              'cursor': 'c$batch-$i',
            },
        ];
        window = window.merge(JournalParser.parse(rows, monitored: true));
      }
      expect(window.entries.length, JournalWindow.maxEntries);
      expect(window.capped, isTrue);
      expect(window.partial, isTrue);
    });

    test('an unmonitored page never touches the window', () {
      const window = JournalWindow();
      final merged = window.merge(const JournalPage.unmonitored());
      expect(identical(merged, window), isTrue);
    });
  });
}
