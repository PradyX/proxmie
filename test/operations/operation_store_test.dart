import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';
import 'fixtures.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final values = <String, String>{};
  bool discardWrites = false;
  setUp(() {
    values.clear();
    discardWrites = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (call) async {
            final args = call.arguments as Map, key = args['key'] as String;
            if (call.method == 'read') return values[key];
            if (call.method == 'write') {
              if (!discardWrites) values[key] = args['value'] as String;
              return null;
            }
            throw UnsupportedError(call.method);
          },
        );
  });
  tearDown(
    () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          null,
        ),
  );
  test(
    'journal writes verify readback and never overwrite connection credential keys',
    () async {
      values['unrelated-token'] = 'synthetic-value';
      final store = SecureOperationStore();
      await store.save([fixtureOperation()]);
      expect((await store.load()).single.target, fixtureOperation().target);
      expect(values['unrelated-token'], 'synthetic-value');
      expect(values, hasLength(2));
      discardWrites = true;
      await expectLater(store.save([]), throwsA(isA<ConnectionFailure>()));
      expect((await store.load()), hasLength(1));
    },
  );
  test(
    'corrupt and future journal formats are retained and reported, without automatic reset',
    () async {
      final store = SecureOperationStore();
      for (final raw in ['broken', '{"schemaVersion":2,"operations":[]}']) {
        values[SecureOperationStore.key] = raw;
        await expectLater(store.load(), throwsA(isA<ConnectionFailure>()));
        expect(values[SecureOperationStore.key], raw);
      }
    },
  );
}
