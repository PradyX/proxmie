import 'dart:convert';
import 'live_connection.dart';

/// Only factors advertised by the server can be submitted.
enum SecondFactor { totp, recovery, yubico }

bool validSecondFactorCode(SecondFactor factor, String input) {
  final code = input.trim();
  return switch (factor) {
    SecondFactor.totp => RegExp(r'^\d{6,8}$').hasMatch(code),
    SecondFactor.recovery => RegExp(
      r'^[0-9a-fA-F]{4}(-[0-9a-fA-F]{4}){3}$',
    ).hasMatch(code),
    SecondFactor.yubico => RegExp(
      r'^[cbdefghijklnrtuv]{32,64}$',
    ).hasMatch(code),
  };
}

class SecondFactorPrompt {
  const SecondFactorPrompt({
    required this.username,
    required this.url,
    required this.factors,
    required this.expiresAt,
    required this.hardwareKeyAvailable,
  });
  final String username;
  final String url;
  final List<SecondFactor> factors;
  final DateTime expiresAt;
  final bool hardwareKeyAvailable;
}

/// Signed half-ticket, held only in memory and never used as request auth.
class SecondFactorChallenge {
  SecondFactorChallenge._(
    this.username,
    this._ticket,
    this.factors,
    this.expiresAt,
    this.hardwareKeyAvailable,
  );
  final String username;
  final String _ticket;
  final List<SecondFactor> factors;
  final DateTime expiresAt;
  final bool hardwareKeyAvailable;
  bool usableAt(DateTime now) => now.isBefore(expiresAt);

  static SecondFactorChallenge? fromLogin(
    Object? payload,
    String username,
    DateTime now,
  ) {
    if (payload is! Map) {
      return null;
    } // Full-ticket parser rejects bad payloads.
    final ticket = payload['ticket'];
    final required = payload['NeedTFA'] == 1 || payload['NeedTFA'] == true;
    final partial =
        ticket is String &&
        (ticket.startsWith('PVE:!tfa!') ||
            ticket.startsWith('PVE:tfa!') ||
            ticket.startsWith('PVE:u2f!'));
    if (!required && !partial) return null;
    const invalid = ConnectionFailure(
      ConnectionProblem.response,
      'The server returned an invalid two-factor challenge. Start sign-in again.',
    );
    if (!required ||
        payload['username'] != username ||
        ticket is! String ||
        ticket.length > 65536) {
      throw invalid;
    }
    // Modern Proxmox signs JSON as ticket data; colons are URI escaped.
    final match = RegExp(
      r'^PVE:!tfa!([^:\r\n]+):([A-Fa-f0-9]{8})::[A-Za-z0-9+/=_-]+$',
    ).firstMatch(ticket);
    if (match == null) {
      if (!ticket.startsWith('PVE:tfa!') && !ticket.startsWith('PVE:u2f!')) {
        throw invalid;
      }
      throw const ConnectionFailure(
        ConnectionProblem.unsupported,
        'This server uses an older two-factor challenge. Use an API token, or sign in through Proxmox’s web interface. Keep two-factor authentication enabled.',
      );
    }
    try {
      final data = jsonDecode(Uri.decodeComponent(match.group(1)!));
      if (data is! Map) throw invalid;
      for (final key in ['totp', 'yubico']) {
        if (data.containsKey(key) && data[key] is! bool) throw invalid;
      }
      final recovery = data['recovery'];
      if (recovery != null &&
          (recovery is! List ||
              recovery.length > 64 ||
              recovery.any((id) => id is! int || id < 0))) {
        throw invalid;
      }
      final issued = DateTime.fromMillisecondsSinceEpoch(
        int.parse(match.group(2)!, radix: 16) * 1000,
      );
      // A local five-minute prompt limit, not a claim about server TTL.
      final start = issued.isBefore(now) ? issued : now;
      final expires = start.add(const Duration(minutes: 5));
      if (!now.isBefore(expires)) throw invalid;
      return SecondFactorChallenge._(
        username,
        ticket,
        List.unmodifiable([
          if (data['totp'] == true) SecondFactor.totp,
          if (recovery is List && recovery.isNotEmpty) SecondFactor.recovery,
          if (data['yubico'] == true) SecondFactor.yubico,
        ]),
        expires,
        data['webauthn'] is Map || data['u2f'] is Map,
      );
    } on ConnectionFailure {
      rethrow;
    } catch (_) {
      throw invalid;
    }
  }

  Map<String, String> responseForm(
    SecondFactor factor,
    String input,
    DateTime now,
  ) {
    if (!usableAt(now)) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'This two-factor prompt has expired. Start sign-in again.',
      );
    }
    if (!factors.contains(factor)) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'This factor is not available for this sign-in.',
      );
    }
    final code = input.trim();
    if (!validSecondFactorCode(factor, code)) {
      throw const ConnectionFailure(
        ConnectionProblem.authentication,
        'Enter a valid code for the selected factor.',
      );
    }
    return {
      'username': username,
      'tfa-challenge': _ticket,
      'password':
          '${factor.name}:${factor == SecondFactor.recovery ? code.toLowerCase() : code}',
    };
  }

  @override
  String toString() => 'SecondFactorChallenge(redacted)';
}

class SecondFactorRequired implements Exception {
  const SecondFactorRequired(this.challenge);
  final SecondFactorChallenge challenge;
  @override
  String toString() => 'SecondFactorRequired(redacted)';
}
