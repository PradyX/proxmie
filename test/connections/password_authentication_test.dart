import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'helpers.dart';

void main() {
  final now = DateTime.utc(2026, 10, 3, 12);
  Map<String, Object> response({
    String user = 'fixture@pve',
    DateTime? issued,
  }) => {
    'username': user,
    'ticket':
        'PVE:$user:${((issued ?? now).millisecondsSinceEpoch ~/ 1000).toRadixString(16)}::c3ludGhldGlj',
    'CSRFPreventionToken': '12345678:c3ludGhldGlj',
  };
  test(
    'password preserves whitespace, requires realm and never prints secrets',
    () {
      final password = PasswordCredential(
        ' fixture@pam ',
        '  synthetic password  ',
      );
      expect(password.id, 'fixture@pam');
      expect(password.secretForStorage, '  synthetic password  ');
      expect(password.toString(), 'PasswordCredential(redacted)');
      for (final user in ['fixture', 'fixture@pve!token', 'fixture\r\n@pve']) {
        expect(
          () => PasswordCredential(user, 'synthetic'),
          throwsA(isA<ConnectionFailure>()),
        );
      }
      expect(
        () => PasswordCredential('fixture@pve', ''),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );
  test(
    'ticket cookie and CSRF are isolated from token headers and diagnostics',
    () {
      final session = TicketAuthentication.parse(
        response(),
        'fixture@pve',
        now,
      );
      final get = session.headersFor('GET');
      expect(get.keys, ['Cookie']);
      expect(
        Uri.decodeComponent(get['Cookie']!.substring('PVEAuthCookie='.length)),
        response()['ticket'],
      );
      expect(
        session.headersFor('POST')['CSRFPreventionToken'],
        response()['CSRFPreventionToken'],
      );
      expect(session.headersFor('DELETE'), contains('CSRFPreventionToken'));
      expect(session.headersFor('POST'), isNot(contains('Authorization')));
      expect(session.toString(), 'TicketAuthentication(redacted)');
      expect(fixtureToken().headersFor('POST').keys, ['Authorization']);
    },
  );
  test(
    'malformed, mismatched, expired and header-injection tickets never authenticate',
    () {
      for (final payload in [
        null,
        [],
        {},
        response(user: 'other@pve'),
        response()..remove('CSRFPreventionToken'),
        response()
          ..['CSRFPreventionToken'] = '12345678:csrf\r\ninjected: header',
        response()..['ticket'] = '${response()['ticket']}\r\ninjected: header',
        response()..['ticket'] = 'PVE:other@pve:12345678::signature',
        response(issued: now.subtract(const Duration(hours: 2))),
      ]) {
        expect(
          () => TicketAuthentication.parse(payload, 'fixture@pve', now),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    },
  );
  test('modern and legacy 2FA challenges never yield a usable session', () {
    for (final payload in [
      response()..['NeedTFA'] = 1,
      response()..['NeedTFA'] = true,
      response()..['ticket'] = 'PVE:!tfa!synthetic-challenge',
      response()..['ticket'] = 'PVE:tfa!fixture@pve:12345678::signature',
      response()
        ..['ticket'] = 'PVE:u2f!fixture@pve!synthetic:12345678::signature',
    ]) {
      expect(
        () => TicketAuthentication.parse(payload, 'fixture@pve', now),
        throwsA(
          isA<ConnectionFailure>()
              .having(
                (e) => e.problem,
                'problem',
                ConnectionProblem.authentication,
              )
              .having(
                (e) => e.message,
                'guidance',
                contains('keep two-factor authentication enabled'),
              ),
        ),
      );
    }
  });
  test(
    'renewal margin respects older server timestamps and future clock skew',
    () {
      final old = TicketAuthentication.parse(
        response(issued: now.subtract(const Duration(minutes: 30))),
        'fixture@pve',
        now,
      );
      expect(old.usableAt(now.add(const Duration(minutes: 84))), isTrue);
      expect(old.usableAt(now.add(const Duration(minutes: 85))), isFalse);
      final future = TicketAuthentication.parse(
        response(issued: now.add(const Duration(hours: 1))),
        'fixture@pve',
        now,
      );
      expect(future.usableAt(now.add(const Duration(minutes: 115))), isFalse);
    },
  );
}
