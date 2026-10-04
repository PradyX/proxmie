import 'dart:convert';
import 'package:flutter/services.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/connections/data/connection_store.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'helpers.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final values = <String, String>{};
  String? failWrite;
  String? failDelete;
  bool failOnce = false;
  bool rejectAbsentDelete = false;
  final options = <Map<String, dynamic>>[];
  setUp(() {
    values.clear();
    options.clear();
    failWrite = null;
    failDelete = null;
    failOnce = false;
    rejectAbsentDelete = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
          const MethodChannel('plugins.it_nomads.com/flutter_secure_storage'),
          (call) async {
            final args = Map<String, dynamic>.from(call.arguments as Map);
            options.add(Map<String, dynamic>.from(args['options'] as Map));
            final key = args['key'] as String;
            switch (call.method) {
              case 'read':
                return values[key];
              case 'write':
                if (key == failWrite && failOnce) {
                  failOnce = false;
                  throw PlatformException(code: 'synthetic-error');
                }
                values[key] = args['value'] as String;
                return null;
              case 'delete':
                if (rejectAbsentDelete && !values.containsKey(key)) {
                  throw PlatformException(
                    code: 'synthetic-absent-keychain-item',
                  );
                }
                if (key == failDelete && failOnce) {
                  failOnce = false;
                  throw PlatformException(code: 'synthetic-error');
                }
                values.remove(key);
                return null;
              default:
                throw UnsupportedError(call.method);
            }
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
    'Android storage preserves migration data and disables automatic reset',
    () async {
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      addTearDown(() => debugDefaultTargetPlatformOverride = null);
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      expect((await store.load())!.id, fixtureConnection().id);
      expect(
        (await store.credentialFor(fixtureConnection())).secretForStorage,
        fixtureToken().secretForStorage,
      );
      expect(options, isNotEmpty);
      for (final value in options) {
        expect(value['resetOnError'], 'false');
        expect(value['migrateWithBackup'], 'true');
        expect(value['migrateOnAlgorithmChange'], 'true');
      }
    },
  );

  test(
    'absent optional Keychain items are not deleted during save, rollback or removal retry',
    () async {
      rejectAbsentDelete = true;
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      final before = Map.of(values);
      failWrite = SecureConnectionStore.catalogKey;
      failOnce = true;
      await expectLater(
        store.save(fixturePasswordConnection(), fixturePassword()),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(values, before);
      await store.save(fixturePasswordConnection(), fixturePassword());
      failWrite = null;
      failDelete = SecureConnectionStore.catalogKey;
      failOnce = true;
      await expectLater(
        store.remove(fixtureConnection().id),
        throwsA(isA<ConnectionFailure>()),
      );
      expect((await store.load())!.autoConnect, false);
      await store.remove(fixtureConnection().id);
      expect(values, isEmpty);
    },
  );
  test(
    'v1 tokens restore unchanged and migrate metadata on the next save',
    () async {
      final legacy = fixtureConnection().toJson()
        ..remove('authenticationMethod');
      final raw = jsonEncode({'schemaVersion': 1, 'profile': legacy});
      values[SecureConnectionStore.catalogKey] = raw;
      values[SecureConnectionStore.tokenKey(fixtureConnection().id)] =
          fixtureToken().secretForStorage;
      final store = SecureConnectionStore();
      final saved = (await store.load())!;
      expect(saved.authenticationMethod, AuthenticationMethod.apiToken);
      expect(
        (await store.credentialFor(saved)).secretForStorage,
        fixtureToken().secretForStorage,
      );
      expect(values[SecureConnectionStore.catalogKey], raw);
      await store.saveMetadata(saved.copyWith(autoConnect: false));
      expect(
        jsonDecode(values[SecureConnectionStore.catalogKey]!)['schemaVersion'],
        2,
      );
      expect((await store.load())!.tokenId, fixtureToken().id);
    },
  );
  test(
    'password is securely separate; switching methods retires old credentials',
    () async {
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      await store.save(fixturePasswordConnection(), fixturePassword());
      final saved = (await store.load())!;
      expect(saved.authenticationMethod, AuthenticationMethod.password);
      expect(saved.username, fixturePassword().id);
      expect(
        values[SecureConnectionStore.catalogKey],
        isNot(contains(fixturePassword().secretForStorage)),
      );
      expect(
        values[SecureConnectionStore.catalogKey],
        isNot(contains('ticket')),
      );
      expect(values[SecureConnectionStore.tokenKey(saved.id)], isNull);
      expect(
        (await store.credentialFor(saved)).secretForStorage,
        fixturePassword().secretForStorage,
      );
      await expectLater(
        store.saveMetadata(fixtureConnection()),
        throwsA(isA<ConnectionFailure>()),
      );
      await store.save(fixtureConnection(), fixtureToken());
      expect(values[SecureConnectionStore.passwordKey(saved.id)], isNull);
      expect(
        (await store.load())!.authenticationMethod,
        AuthenticationMethod.apiToken,
      );
    },
  );
  test(
    'failed method switch or credential cleanup rolls back all owned records',
    () async {
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      final before = Map.of(values);
      failWrite = SecureConnectionStore.catalogKey;
      failOnce = true;
      await expectLater(
        store.save(fixturePasswordConnection(), fixturePassword()),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(values, before);
      failDelete = SecureConnectionStore.tokenKey(fixtureConnection().id);
      failOnce = true;
      await expectLater(
        store.save(fixturePasswordConnection(), fixturePassword()),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(values, before);
    },
  );
  test(
    'failed password removal disables reconnection and remains retryable',
    () async {
      final store = SecureConnectionStore();
      await store.save(fixturePasswordConnection(), fixturePassword());
      values['theme_mode'] = 'dark';
      failDelete = SecureConnectionStore.passwordKey(fixtureConnection().id);
      failOnce = true;
      await expectLater(
        store.remove(fixtureConnection().id),
        throwsA(isA<ConnectionFailure>()),
      );
      expect((await store.load())!.autoConnect, false);
      await store.remove(fixtureConnection().id);
      expect(values, {'theme_mode': 'dark'});
    },
  );
  test('mismatched auth metadata cannot replace saved credentials', () async {
    final store = SecureConnectionStore();
    await store.save(fixtureConnection(), fixtureToken());
    final before = Map.of(values);
    await expectLater(
      store.save(fixturePasswordConnection(), fixtureToken()),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(values, before);
    final invalid = fixturePasswordConnection().toJson()
      ..['authenticationMethod'] = 'unsupported';
    values[SecureConnectionStore.catalogKey] = jsonEncode({
      'schemaVersion': 2,
      'profile': invalid,
    });
    final corrupt = Map.of(values);
    await expectLater(store.load(), throwsA(isA<ConnectionFailure>()));
    expect(values, corrupt);
  });
  test(
    'failed removal-intent write preserves credentials and reports reconnection uncertainty',
    () async {
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      final before = Map.of(values);
      failWrite = SecureConnectionStore.catalogKey;
      failOnce = true;
      await expectLater(
        store.remove(fixtureConnection().id),
        throwsA(
          isA<ConnectionFailure>().having(
            (error) => error.message,
            'recovery explanation',
            contains('automatic reconnection may still be enabled'),
          ),
        ),
      );
      expect(values, before);
    },
  );
  test(
    'interrupted removal disables startup reconnection and can be retried',
    () async {
      final store = SecureConnectionStore();
      for (final failedKey in [
        SecureConnectionStore.tokenKey(fixtureConnection().id),
        SecureConnectionStore.catalogKey,
      ]) {
        await store.save(fixtureConnection(), fixtureToken());
        values['theme_mode'] = 'dark';
        failDelete = failedKey;
        failOnce = true;
        await expectLater(
          store.remove(fixtureConnection().id),
          throwsA(isA<ConnectionFailure>()),
        );
        expect((await SecureConnectionStore().load())!.autoConnect, isFalse);
        await store.remove(fixtureConnection().id);
        expect(values, {'theme_mode': 'dark'});
      }
    },
  );
  test('removal preserves another profile and corrupt catalog data', () async {
    final store = SecureConnectionStore();
    await store.save(fixtureConnection(), fixtureToken());
    final before = Map.of(values);
    await expectLater(
      store.remove('server-${List.filled(32, 'b').join()}'),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(values, before);
    values[SecureConnectionStore.catalogKey] = '{invalid';
    final corrupt = Map.of(values);
    await expectLater(
      store.remove(fixtureConnection().id),
      throwsA(isA<ConnectionFailure>()),
    );
    expect(values, corrupt);
  });
  test(
    'metadata round-trips; secret is separate; deletion preserves unrelated settings',
    () async {
      values['theme_mode'] = 'dark';
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      final saved = (await store.load())!;
      expect(saved.backupVerified, isTrue);
      expect(
        values[SecureConnectionStore.catalogKey],
        isNot(contains(fixtureToken().secretForStorage)),
      );
      expect((await store.credentialFor(saved)).id, saved.tokenId);
      await store.remove(saved.id);
      expect(values, {'theme_mode': 'dark'});
    },
  );
  test(
    'failed metadata write rolls back the old metadata and credential',
    () async {
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      final before = Map.of(values);
      failWrite = SecureConnectionStore.catalogKey;
      failOnce = true;
      await expectLater(
        store.save(
          fixtureConnection(autoConnect: false),
          ApiToken(fixtureToken().id, 'another-synthetic-token'),
        ),
        throwsA(isA<ConnectionFailure>()),
      );
      expect(values, before);
    },
  );
  test(
    'unknown versions and corrupt records are preserved rather than erased',
    () async {
      final store = SecureConnectionStore();
      for (final raw in [
        jsonEncode({'schemaVersion': 3, 'profile': {}}),
        '{invalid',
        jsonEncode({
          'schemaVersion': 1,
          'profile': {'id': 'broken'},
        }),
      ]) {
        values[SecureConnectionStore.catalogKey] = raw;
        await expectLater(store.load(), throwsA(isA<ConnectionFailure>()));
        expect(values[SecureConnectionStore.catalogKey], raw);
      }
    },
  );
  test(
    'missing credential is sign-in needed; schema cannot enable an unrelated backup',
    () async {
      final store = SecureConnectionStore();
      await store.save(fixtureConnection(), fixtureToken());
      values.remove(SecureConnectionStore.tokenKey(fixtureConnection().id));
      await expectLater(
        store.credentialFor((await store.load())!),
        throwsA(
          isA<ConnectionFailure>().having(
            (e) => e.problem,
            'problem',
            ConnectionProblem.authentication,
          ),
        ),
      );
      final json = fixtureConnection().toJson()
        ..['backupFingerprint'] = List.filled(64, 'b').join();
      expect(
        () => SavedConnection.fromJson(json),
        throwsA(isA<ConnectionFailure>()),
      );
    },
  );
}
