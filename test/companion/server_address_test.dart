import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/features/companion/domain/server_address.dart';

void main() {
  group('address suggestions are hints, not network detection', () {
    test('matches only the Tailscale IPv4 range boundaries', () {
      for (final host in ['100.64.0.0', '100.127.255.255']) {
        expect(ServerAddress.parse(host).hint, AddressKind.tailscale);
      }
      for (final host in ['100.63.255.255', '100.128.0.0', '100.200.1.2']) {
        expect(ServerAddress.parse(host).hint, AddressKind.other);
      }
    });
    test('matches MagicDNS on a domain boundary and supported IPv6 prefix', () {
      expect(
        ServerAddress.parse('https://PVE.LAB.TS.NET:8006').hint,
        AddressKind.tailscale,
      );
      expect(
        ServerAddress.parse('pve.ts.net.evil.example').hint,
        AddressKind.other,
      );
      expect(ServerAddress.parse('notts.net').hint, AddressKind.other);
      expect(
        ServerAddress.parse('https://[fd7a:115c:a1e0::7]:8006').hint,
        AddressKind.tailscale,
      );
      expect(
        ServerAddress.parse('https://[fd7a:115c:a1e1::7]:8006').hint,
        AddressKind.other,
      );
    });
    test(
      'private IPv4 ranges have correct boundaries; hostnames stay uncertain',
      () {
        for (final host in [
          '10.0.0.1',
          '172.16.0.1',
          '172.31.255.255',
          '192.168.1.5',
        ]) {
          expect(ServerAddress.parse(host).hint, AddressKind.local);
        }
        for (final host in [
          '172.15.255.255',
          '172.32.0.0',
          'pve.local',
          'pve',
          '8.8.8.8',
        ]) {
          expect(ServerAddress.parse(host).hint, AddressKind.other);
        }
      },
    );
  });
  test(
    'retains explicit schemes and ports; supplies only a missing https scheme',
    () {
      expect(
        ServerAddress.parse('  192.168.1.10:8006  ').url,
        'https://192.168.1.10:8006',
      );
      expect(
        ServerAddress.parse('http://pve.local:8123/').url,
        'http://pve.local:8123',
      );
      expect(ServerAddress.parse('pve.local').url, 'https://pve.local');
      expect(
        ServerAddress.parse('https://[fd7a:115c:a1e0::7]:8006').url,
        'https://[fd7a:115c:a1e0::7]:8006',
      );
    },
  );
  test('rejects credentials, ambiguous page URLs, and invalid endpoints', () {
    for (final input in [
      '',
      'https://',
      'ftp://pve.local',
      'https://root:secret@pve.local',
      'https://pve.local/?token=secret',
      'https://pve.local/#console',
      'https://pve.local/dashboard',
      '999.168.1.1',
      'bad host',
      'https://host:0',
      'https://host:70000',
      'https://host:abc',
      'https://[broken]:8006',
    ]) {
      expect(
        () => ServerAddress.parse(input),
        throwsFormatException,
        reason: input,
      );
    }
  });
}
