import 'package:proxmie/features/provisioning/data/provisioning_store.dart';
import 'package:proxmie/features/provisioning/domain/provisioning.dart';

/// A working provisioning journal for tests that exercise connection removal,
/// which verifies deletion of this store beside the other two.
class MemoryProvisioningStore implements ProvisioningStore {
  List<ProvisionRecord> records = [];
  final events = <String>[];
  bool failSave = false;
  @override
  Future<List<ProvisionRecord>> load() async => SecureProvisioningStore.decode(
    SecureProvisioningStore.encode(records),
  );
  @override
  Future<void> save(List<ProvisionRecord> values) async {
    events.add('journal:${values.isEmpty ? 'empty' : values.first.phase.name}');
    if (failSave) throw SecureProvisioningStore.failure;
    records = SecureProvisioningStore.decode(
      SecureProvisioningStore.encode(values),
    );
  }
}
