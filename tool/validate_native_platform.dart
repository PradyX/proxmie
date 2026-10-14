// Developer-only: synthetic records in prefixed keys, never a production profile.
// Run three separate processes; each launch advances the isolated test marker.
// Optional loopback TLS fixture: --dart-define=VALIDATION_PIN=<public SHA-256>.
import 'dart:convert';
import 'dart:io';
import 'package:dio/dio.dart';
import 'package:workmanager_android/workmanager_android.dart';
import 'package:proxmie/features/notifications/data/android_task_dispatcher.dart';
import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:proxmie/core/platform/platform_capabilities.dart';
import 'package:proxmie/storage/platform_secure_storage.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';
import 'package:proxmie/features/connections/data/connection_store.dart';
import 'package:proxmie/features/connections/data/proxmox_transport_io.dart';
import 'package:proxmie/features/connections/domain/live_connection.dart';
import 'package:proxmie/features/console/data/console_socket_io.dart';
import 'package:proxmie/features/notifications/application/background_worker.dart';
import 'package:proxmie/features/notifications/data/local_delivery_store.dart';
import 'package:proxmie/features/notifications/data/notification_store.dart';
import 'package:proxmie/features/notifications/data/system_alerts.dart';
import 'package:proxmie/features/notifications/domain/local_delivery.dart';
import 'package:proxmie/features/notifications/domain/notification_history.dart';
import 'package:proxmie/features/operations/data/operation_store.dart';
import 'package:proxmie/features/provisioning/data/provisioning_store.dart';
import 'package:proxmie/features/storage/data/restore_store.dart';
import 'package:proxmie/features/widgets/data/lab_widgets.dart';

/// Prefixes keys on every OS, including Linux/Windows where the plugin exposes
/// no namespace option. Delegates to the same options used by production stores.
class _IsolatedStorage extends FlutterSecureStorage {
  static const prefix = 'proxmie.roadmap5.validation.v1.';
  static const delegate = PlatformSecureStorage.connectionRecords;
  @override
  Future<String?> read({
    required String key,
    AppleOptions? iOptions,
    AndroidOptions? aOptions,
    LinuxOptions? lOptions,
    WebOptions? webOptions,
    AppleOptions? mOptions,
    WindowsOptions? wOptions,
  }) => delegate.read(key: '$prefix$key');
  @override
  Future<void> write({
    required String key,
    required String? value,
    AppleOptions? iOptions,
    AndroidOptions? aOptions,
    LinuxOptions? lOptions,
    WebOptions? webOptions,
    AppleOptions? mOptions,
    WindowsOptions? wOptions,
  }) => delegate.write(key: '$prefix$key', value: value);
  @override
  Future<void> delete({
    required String key,
    AppleOptions? iOptions,
    AndroidOptions? aOptions,
    LinuxOptions? lOptions,
    WebOptions? webOptions,
    AppleOptions? mOptions,
    WindowsOptions? wOptions,
  }) => delegate.delete(key: '$prefix$key');
}

void require(bool condition, String code) {
  if (!condition) throw StateError(code);
}

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  final receipt = <String, Object>{
    'platform': Platform.operatingSystem,
    'step': const int.fromEnvironment('VALIDATION_STEP'),
    'productionCredentialsUsed': false,
    'liveServerRequests': 0,
  };
  var message = 'Checking isolated native storage…';
  void show() => runApp(
    MaterialApp(
      home: Scaffold(
        body: SafeArea(
          child: Center(
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: SelectableText(message),
            ),
          ),
        ),
      ),
    ),
  );
  show();
  final storage = _IsolatedStorage();
  final connection = SecureConnectionStore(storage: storage);
  final operations = SecureOperationStore(storage: storage);
  final history = SecureNotificationStore(storage: storage);
  final provisioning = SecureProvisioningStore(storage: storage);
  final restores = SecureRestoreStore(storage: storage);
  final delivery = SecureLocalDeliveryStore(storage: storage);
  const id = 'server-55555555555555555555555555555555';
  const marker = 'validation.step';
  final keys = [
    SecureConnectionStore.catalogKey,
    SecureConnectionStore.tokenKey(id),
    SecureConnectionStore.passwordKey(id),
    SecureOperationStore.key,
    SecureNotificationStore.key,
    SecureProvisioningStore.key,
    SecureRestoreStore.key,
    SecureLocalDeliveryStore.key,
    marker,
  ];
  try {
    await (() async {
      final capabilities = PlatformCapabilities.current;
      // Exercise real unsupported method-channel/scheduler boundaries at startup.
      if (!capabilities.systemAlerts) {
        final alerts = NativeSystemAlerts();
        await alerts.initialize((_) {});
        require(
          !await alerts.permission(request: true),
          'unsupported-alert-permission',
        );
        await alerts.enable(true, 1);
        await alerts.preview();
        alerts.dispose();
      }
      if (!capabilities.widgets) {
        final widgets = NativeLabWidgets();
        await widgets.initialize((_) {});
        await widgets.publish('{}');
        widgets.dispose();
      }
      if (!capabilities.periodicWorker) {
        await BackgroundWorker.initialize();
        await BackgroundWorker.schedulePeriodic(15);
        await BackgroundWorker.cancel();
      }
      receipt['unsupportedNativeBoundariesPassed'] = true;
      final requestedStep = receipt['step'] as int;
      final previousStep = await storage.read(key: marker);
      final step = requestedStep == 0
          ? int.parse(previousStep ?? '0') + 1
          : requestedStep;
      receipt['step'] = step;
      if (step == 1) {
        require(
          await storage.read(key: marker) == null,
          'unfinished-validation',
        );
        for (final key in keys) {
          require(
            await storage.read(key: key) == null,
            'existing-validation-record',
          );
        }
        await validateTls(receipt);
        if (Platform.isAndroid) {
          await _validateAndroidWorker(storage);
          receipt['syntheticHeadlessWorkerPassed'] = true;
        }
        final profile = SavedConnection(
          id: id,
          name: 'Isolated native validation',
          primary: ServerAddress.parse('https://localhost:18443'),
          kind: AddressKind.other,
          tokenId: 'fixture@pve!native',
          primaryFingerprint: 'a' * 64,
        );
        await connection.save(
          profile,
          ApiToken(profile.tokenId, 'synthetic-only'),
        );
        await operations.save([]);
        await history.save(const NotificationLedger());
        await provisioning.save([]);
        await restores.save([]);
        await delivery.save(const LocalDeliveryPreferences());
        await storage.write(key: marker, value: '1');
        message =
            'PASS · isolated token and all journals saved. Stop this process and run VALIDATION_STEP=2.';
      } else {
        require(step == 2 || step == 3, 'invalid-validation-step');
        require(
          await storage.read(key: marker) == '${step - 1}',
          'wrong-restart-sequence',
        );
        final saved = await connection.load();
        require(saved?.id == id, 'profile-restart');
        final credential = await connection.credentialFor(saved!);
        require(
          credential.secretForStorage == 'synthetic-only',
          'credential-restart',
        );
        await operations.load();
        await history.load();
        await provisioning.load();
        await restores.load();
        await delivery.load();
        if (step == 2) {
          require(
            saved.authenticationMethod == AuthenticationMethod.apiToken,
            'token-method',
          );
          final passwordProfile = SavedConnection.fromJson({
            ...saved.toJson(),
            'authenticationMethod': 'password',
            'tokenId': '',
            'username': 'fixture@pve',
          });
          await connection.save(
            passwordProfile,
            PasswordCredential('fixture@pve', 'synthetic-only'),
          );
          require(
            await storage.read(key: SecureConnectionStore.tokenKey(id)) == null,
            'token-retirement',
          );
          await storage.write(key: marker, value: '2');
          message =
              'PASS · token and all journals restored in a new process. Password saved; run VALIDATION_STEP=3.';
        } else {
          require(
            saved.authenticationMethod == AuthenticationMethod.password,
            'password-method',
          );
          final raw = await storage.read(key: SecureConnectionStore.catalogKey);
          for (final invalid in ['{"schemaVersion":999}', '{corrupt']) {
            await storage.write(
              key: SecureConnectionStore.catalogKey,
              value: invalid,
            );
            var rejected = false;
            try {
              await connection.load();
            } on ConnectionFailure {
              rejected = true;
            }
            require(rejected, 'invalid-record-accepted');
            require(
              await storage.read(key: SecureConnectionStore.catalogKey) ==
                  invalid,
              'invalid-record-changed',
            );
          }
          await storage.write(
            key: SecureConnectionStore.catalogKey,
            value: raw,
          );
          await storage.delete(key: SecureConnectionStore.passwordKey(id));
          var missingRejected = false;
          try {
            await connection.credentialFor(saved);
          } on ConnectionFailure {
            missingRejected = true;
          }
          require(missingRejected, 'missing-credential-accepted');
          await connection.save(
            saved,
            PasswordCredential('fixture@pve', 'synthetic-only'),
          );
          await connection.remove(id);
          require(await connection.load() == null, 'profile-removal');
          for (final key in keys) {
            if (await storage.read(key: key) != null) {
              await storage.delete(key: key);
            }
            require(await storage.read(key: key) == null, 'record-removal');
          }
          receipt['verifiedRemoval'] = true;
          message =
              'PASS · password restored, corrupt/future records preserved, missing credential rejected, all synthetic records removed.';
        }
      }
      receipt['passed'] = true;
    })().timeout(const Duration(seconds: 90));
  } catch (error) {
    // Keep failed records available for review; never clear an inaccessible vault.
    receipt['passed'] = false;
    receipt['errorType'] = error.runtimeType.toString();
    // Sanitized failure code only: names the failing boundary without exposing
    // stored values. ConnectionFailure.toString() carries its problem name.
    receipt['errorDetail'] = error is ConnectionFailure
        ? 'ConnectionFailure(${error.problem.name})'
        : error.toString();
    message =
        'FAIL · ${error.runtimeType}. Existing records preserved. Check native secure storage and the validation sequence.';
  }
  // Flutter forwards print through the VM service on mobile; raw stdout is
  // not reliably surfaced by Android/iOS launchers. Receipts contain no secrets.
  // ignore: avoid_print
  print('PROXMIE_NATIVE_VALIDATION ${jsonEncode(receipt)}');
  show();
}

Future<void> validateTls(Map<String, Object> receipt) async {
  const pin = String.fromEnvironment('VALIDATION_PIN');
  if (pin.isEmpty) {
    receipt['tls'] = 'not requested';
    return;
  }
  require(RegExp(r'^[a-f0-9]{64}$').hasMatch(pin), 'invalid-fixture-pin');
  final address = ServerAddress.parse('https://localhost:18443');
  final transport = NativeProxmoxTransport();
  try {
    await transport.inspect(address, CancelToken());
    throw StateError('untrusted-certificate-accepted');
  } on ConnectionFailure catch (error) {
    require(
      error.problem == ConnectionProblem.certificate &&
          error.certificate?.fingerprint == pin,
      'untrusted-certificate-result',
    );
  }
  final cert = await transport.inspect(
    address,
    CancelToken(),
    expectedFingerprint: pin,
  );
  const tokenId = 'fixture@pve!native';
  final data = await transport.read(
    address,
    ApiToken(tokenId, 'synthetic-only'),
    cert,
    CancelToken(),
  );
  require((data['version'] as Map)['version'] == '9.2.3', 'tls-read');
  for (final entry in {
    'denied': ConnectionProblem.permission,
    'redirect': ConnectionProblem.address,
  }.entries) {
    var rejected = false;
    try {
      await transport.read(
        address,
        ApiToken(tokenId, entry.key),
        cert,
        CancelToken(),
      );
    } on ConnectionFailure catch (error) {
      rejected = error.problem == entry.value;
    }
    require(rejected, 'tls-${entry.key}');
  }
  var wrongPinRejected = false;
  try {
    await transport.inspect(
      address,
      CancelToken(),
      expectedFingerprint: '0' * 64,
    );
  } on ConnectionFailure catch (error) {
    wrongPinRejected = error.problem == ConnectionProblem.certificateChanged;
  }
  require(wrongPinRejected, 'wrong-pin');
  const factory = NativeConsoleSocketFactory();
  final headers = {
    'Authorization': ApiToken(tokenId, 'synthetic-only').authorization,
  };
  final wrongCert = CertificateDetails(
    fingerprint: '0' * 64,
    subject: cert.subject,
    issuer: cert.issuer,
    validFrom: cert.validFrom,
    validUntil: cert.validUntil,
  );
  for (final entry in {
    '/console': wrongCert,
    '/console-redirect': cert,
  }.entries) {
    var rejected = false;
    try {
      final socket = await factory.open(
        uri: Uri.parse('wss://localhost:18443${entry.key}'),
        certificate: entry.value,
        headers: headers,
      );
      await socket.close();
    } on ConnectionFailure {
      rejected = true;
    }
    require(rejected, 'unsafe-console');
  }
  final socket = await factory.open(
    uri: Uri.parse('wss://localhost:18443/console'),
    certificate: cert,
    headers: headers,
  );
  try {
    require(
      utf8.decode(
            await socket.incoming.first.timeout(const Duration(seconds: 10)),
          ) ==
          'synthetic-console',
      'console-bytes',
    );
  } finally {
    await socket.close();
  }
  receipt['tls'] =
      'pinned REST/WSS, untrusted/wrong pin, denial, redirect rejection';
}

const _workerName = 'proxmie.roadmap5.synthetic-worker';
const _workerReceiptKey = 'validation.worker';

@pragma('vm:entry-point')
void nativeValidationDispatcher() {
  installAndroidTaskHandler((task) async {
    if (task != _workerName) return true;
    await _IsolatedStorage().write(key: _workerReceiptKey, value: 'passed');
    return true;
  });
}

Future<void> _validateAndroidWorker(_IsolatedStorage storage) async {
  final scheduler = WorkmanagerAndroid();
  await scheduler.initialize(nativeValidationDispatcher);
  await scheduler.cancelByUniqueName(_workerName);
  if (await storage.read(key: _workerReceiptKey) != null) {
    await storage.delete(key: _workerReceiptKey);
  }
  try {
    await scheduler.registerOneOffTask(_workerName, _workerName);
    var passed = false;
    for (var attempt = 0; attempt < 60; attempt++) {
      if (await storage.read(key: _workerReceiptKey) == 'passed') {
        passed = true;
        break;
      }
      await Future<void>.delayed(const Duration(milliseconds: 500));
    }
    require(passed, 'headless-worker-no-receipt');
  } finally {
    await scheduler.cancelByUniqueName(_workerName);
    if (await storage.read(key: _workerReceiptKey) != null) {
      await storage.delete(key: _workerReceiptKey);
    }
  }
}
