import 'package:flutter/material.dart';
import 'package:proxmie/features/inventory/presentation/live_resource_pages.dart';

class NodesPage extends StatelessWidget {
  const NodesPage({super.key, this.nodeId});
  final String? nodeId;
  @override
  Widget build(BuildContext context) => LiveNodesPage(nodeId: nodeId);
}
