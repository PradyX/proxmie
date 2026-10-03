import 'package:flutter/material.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';

class GuestsPage extends StatelessWidget {
  const GuestsPage({super.key, this.guestId});
  final String? guestId;
  @override
  Widget build(BuildContext context) => LiveGuestsPage(guestId: guestId);
}
