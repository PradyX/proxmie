import 'dart:convert';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/data/operation_parser.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';
import 'package:proxmie/features/operations/domain/guest_operation.dart';
import 'fixtures.dart';

void main() {
  test(
    'task reference binds node, guest type, ID and action without exposing user data',
    () {
      final operation = fixtureOperation();
      expect(
        OperationParser.taskId(
          operation.taskId,
          operation.target,
          operation.action,
        ),
        operation.taskId,
      );
      for (final wrong in [
        operation.taskId!.replaceFirst('alpha', 'beta'),
        operation.taskId!.replaceFirst('qmshutdown', 'vzshutdown'),
        operation.taskId!.replaceFirst(':100:', ':101:'),
        null,
        'UPID:invalid',
      ]) {
        expect(
          () =>
              OperationParser.taskId(wrong, operation.target, operation.action),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    },
  );
  test(
    'exact-path grant with propagation zero permits preflight; absent grant and changed targets reject it',
    () {
      final target = fixtureOperation().target;
      final data = {
        'permissions': {
          '/vms/100': {'VM.PowerMgmt': 0},
        },
        'current': {'vmid': 100, 'status': 'running', 'name': 'Atlas'},
      };
      OperationParser.preflight(data, target, GuestAction.shutdown, 'Atlas');
      for (final current in [
        {'vmid': 101, 'status': 'running'},
        {'vmid': 100, 'status': 'stopped'},
        {'vmid': 100, 'status': 'running', 'lock': 'backup'},
        {'vmid': 100, 'status': 'running', 'name': 'Changed'},
        {
          'vmid': 100,
          'status': 'running',
          'ha': {'managed': 1},
        },
      ]) {
        expect(
          () => OperationParser.preflight(
            {...data, 'current': current},
            target,
            GuestAction.shutdown,
            'Atlas',
          ),
          throwsA(isA<ConnectionFailure>()),
        );
      }
      expect(
        () => OperationParser.preflight(
          {
            ...data,
            'permissions': {
              '/': {'VM.PowerMgmt': 1},
            },
          },
          target,
          GuestAction.shutdown,
          'Atlas',
        ),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.permission,
          ),
        ),
      );
    },
  );
  test(
    'only stopped plus OK confirms completion; failures are sanitized and malformed states unknown',
    () {
      final op = fixtureOperation();
      final base = {
        'upid': op.taskId,
        'node': 'alpha',
        'id': '100',
        'type': 'qmshutdown',
      };
      expect(
        OperationParser.taskStatus({...base, 'status': 'running'}, op),
        OperationPhase.running,
      );
      expect(
        OperationParser.taskStatus({
          ...base,
          'status': 'stopped',
          'exitstatus': 'OK',
        }, op),
        OperationPhase.succeeded,
      );
      expect(
        OperationParser.taskStatus({
          ...base,
          'status': 'stopped',
          'exitstatus': 'private details',
        }, op),
        OperationPhase.failed,
      );
      for (final patch in [
        {'status': 'stopped'},
        {'status': 'running', 'exitstatus': 'OK'},
        {'status': 'stopped', 'exitstatus': 'OK', 'id': '101'},
      ]) {
        expect(
          () => OperationParser.taskStatus({...base, ...patch}, op),
          throwsA(isA<ConnectionFailure>()),
        );
      }
    },
  );
  test(
    'journal round-trip preserves scope and restores an interrupted submission as uncertain',
    () {
      final op = fixtureOperation(phase: OperationPhase.submitting);
      final raw = SecureOperationStore.encode([op]);
      final restored = SecureOperationStore.decode(raw).single;
      expect(restored.target, op.target);
      expect(restored.phase, OperationPhase.uncertain);
      expect(restored.taskId, op.taskId);
      expect(restored.routes, op.routes);
      expect(raw, isNot(contains('Authorization')));
      expect(raw, isNot(contains('secret')));
      final json = jsonDecode(raw) as Map;
      for (final bad in [
        'garbage',
        jsonEncode({...json, 'schemaVersion': 2}),
        jsonEncode({
          ...json,
          'operations': [
            ...(json['operations'] as List),
            ...(json['operations'] as List),
          ],
        }),
      ]) {
        expect(
          () => SecureOperationStore.decode(bad),
          throwsA(
            isA<ConnectionFailure>().having(
              (e) => e.problem,
              'problem',
              ConnectionProblem.storage,
            ),
          ),
        );
      }
    },
  );
}
