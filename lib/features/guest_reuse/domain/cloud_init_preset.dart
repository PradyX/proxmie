import 'package:proxmie/i18n/strings.g.dart';
import 'dart:convert';
import 'dart:io';
import 'package:proxmie/features/connections/domain/live_connection.dart';

/// Only public SSH keys are retained. Passwords and private keys have no
/// representation in a reusable preset or a creation receipt.
class CloudInitPreset {
  const CloudInitPreset({
    required this.id,
    required this.connectionId,
    required this.name,
    required this.user,
    required this.sshKeys,
    this.ipv4 = 'dhcp',
    this.gateway = '',
    this.nameserver = '',
    this.searchDomain = '',
  });
  final String id, connectionId, name, user, sshKeys;
  final String ipv4, gateway, nameserver, searchDomain;

  static const fields = {
    'ciuser',
    'sshkeys',
    'ipconfig0',
    'nameserver',
    'searchdomain',
    'citype',
  };
  static ConnectionFailure get invalid =>
      ConnectionFailure(ConnectionProblem.response, t.guestReuse.invalidPreset);

  static bool ipv4Address(String text) {
    final ip = InternetAddress.tryParse(text);
    return ip?.type == InternetAddressType.IPv4 && text == ip!.address;
  }

  static bool hostname(String text) =>
      text.length <= 253 &&
      text
          .split('.')
          .every(
            (label) => RegExp(
              r'^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$',
            ).hasMatch(label),
          );
  static String publicKeys(String text) {
    if (text.length > 16384 || text.contains('PRIVATE KEY')) throw invalid;
    final lines = text.trim().split('\n').map((s) => s.trim()).toList();
    if (lines.isEmpty || lines.length > 16) throw invalid;
    for (final line in lines) {
      final parts = line.split(RegExp(r'\s+'));
      if (parts.length < 2 ||
          !{
            'ssh-ed25519',
            'ssh-rsa',
            'ecdsa-sha2-nistp256',
            'ecdsa-sha2-nistp384',
            'ecdsa-sha2-nistp521',
          }.contains(parts[0]) ||
          RegExp(r'[\x00-\x1f\x7f]').hasMatch(line)) {
        throw invalid;
      }
      try {
        final data = base64.decode(parts[1]);
        if (data.length < 32 || data.length > 8192) throw invalid;
        // The SSH wire key must identify the same algorithm as the line.
        final length =
            (data[0] << 24) | (data[1] << 16) | (data[2] << 8) | data[3];
        if (length < 1 ||
            length + 4 > data.length ||
            utf8.decode(data.sublist(4, length + 4)) != parts[0]) {
          throw invalid;
        }
      } catch (_) {
        throw invalid;
      }
    }
    return lines.join('\n');
  }

  Map<String, String> get configuration {
    if (!RegExp(r'^[a-z_][a-z0-9_-]{0,31}$').hasMatch(user) ||
        name.trim().isEmpty ||
        name.length > 80 ||
        RegExp(r'[\x00-\x1f\x7f]').hasMatch(name)) {
      throw invalid;
    }
    if (ipv4 != 'dhcp') {
      final pieces = ipv4.split('/');
      final prefix = pieces.length == 2 ? int.tryParse(pieces[1]) : null;
      if (prefix == null ||
          prefix < 0 ||
          prefix > 32 ||
          !ipv4Address(pieces[0])) {
        throw invalid;
      }
    }
    if ((gateway.isNotEmpty && (ipv4 == 'dhcp' || !ipv4Address(gateway))) ||
        (nameserver.isNotEmpty && !nameserver.split(' ').every(ipv4Address)) ||
        (searchDomain.isNotEmpty && !hostname(searchDomain))) {
      throw invalid;
    }
    return Map.unmodifiable({
      'ciuser': user,
      'sshkeys': Uri.encodeComponent(publicKeys(sshKeys)),
      'ipconfig0': 'ip=$ipv4${gateway.isEmpty ? '' : ',gw=$gateway'}',
      if (nameserver.isNotEmpty) 'nameserver': nameserver,
      if (searchDomain.isNotEmpty) 'searchdomain': searchDomain,
      'citype': 'nocloud',
    });
  }

  Map<String, Object?> toJson() => {
    'id': id,
    'connectionId': connectionId,
    'name': name,
    'user': user,
    'sshKeys': publicKeys(sshKeys),
    'ipv4': ipv4,
    'gateway': gateway,
    'nameserver': nameserver,
    'searchDomain': searchDomain,
  };
  factory CloudInitPreset.fromJson(Map data) {
    final result = CloudInitPreset(
      id: data['id'] as String,
      connectionId: data['connectionId'] as String,
      name: data['name'] as String,
      user: data['user'] as String,
      sshKeys: data['sshKeys'] as String,
      ipv4: data['ipv4'] as String,
      gateway: data['gateway'] as String,
      nameserver: data['nameserver'] as String,
      searchDomain: data['searchDomain'] as String,
    );
    if (!RegExp(r'^preset-[a-f0-9]{32}$').hasMatch(result.id) ||
        !RegExp(r'^server-[a-f0-9]{32}$').hasMatch(result.connectionId)) {
      throw invalid;
    }
    result.configuration;
    return result;
  }
}
