import 'server_address.dart';

class ServerProfile {
  const ServerProfile({
    required this.id,
    required this.name,
    required this.primary,
    required this.kind,
    this.localBackup,
  });
  final String id;
  final String name;
  final ServerAddress primary;
  final AddressKind kind;
  final ServerAddress? localBackup;
}

enum GuestKind { vm, container }

extension GuestKindLabel on GuestKind {
  String get label =>
      this == GuestKind.vm ? 'Virtual machine' : 'LXC container';
  String get shortLabel => this == GuestKind.vm ? 'VM' : 'LXC';
  String get pluralLabel => this == GuestKind.vm ? 'VMs' : 'LXCs';
}
