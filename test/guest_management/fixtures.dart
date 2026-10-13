import 'package:proxmie/features/guest_management/data/guest_change_store.dart';
import 'package:proxmie/features/guest_management/domain/guest_change.dart';

class MemoryChanges implements GuestChangeStore {
  List<GuestChange> entries = [];
  bool fail = false;
  final events = <String>[];
  @override
  Future<List<GuestChange>> load() async =>
      SecureGuestChangeStore.decode(SecureGuestChangeStore.encode(entries));
  @override
  Future<void> save(List<GuestChange> values) async {
    if (fail) throw SecureGuestChangeStore.failure;
    events.add('save');
    entries = SecureGuestChangeStore.decode(
      SecureGuestChangeStore.encode(values),
    );
  }
}
