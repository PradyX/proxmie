import 'package:flutter/material.dart';
import 'package:flutter_dotenv/flutter_dotenv.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:proxmie/app.dart';
import 'package:proxmie/features/connections/presentation/server_setup_page.dart';
import 'package:proxmie/firebase_initializer.dart';

void main() {
  testWidgets('opens the initial screen before Firebase is configured', (
    tester,
  ) async {
    // Startup must work without native Firebase config or generated options.
    await FirebaseInitializer.init();
    dotenv.loadFromString(envString: 'API_BASE_URL=https://dummyjson.com/auth');

    await tester.pumpWidget(const ProviderScope(child: ProxmieApp()));
    await tester.pumpAndSettle();

    expect(find.byType(ServerSetupPage), findsOneWidget);
    expect(find.byType(MaterialApp), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
