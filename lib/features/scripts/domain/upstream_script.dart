import '../data/catalog_parser.dart';
import 'script_catalog.dart';

/// Rebuild a single command from a validated public source URL. Catalog shell
/// text, environment assignments and substitutions are never interpreted.
class UpstreamScript {
  const UpstreamScript._(this.entry, this.source);
  final CommunityScript entry;
  final Uri source;

  static UpstreamScript? fromEntry(CommunityScript entry) {
    final source = CatalogParser.sourceUrl(entry.source?.toString());
    return source == null ? null : UpstreamScript._(entry, source);
  }

  Uri get rawSource => Uri.https(
    'raw.githubusercontent.com',
    source.path.replaceFirst('/blob/', '/'),
  );

  String get command =>
      '${entry.preferDebian ? "var_os='debian' " : ''}'
      "bash -c 'script=\$(curl -fsSL -- \"$rawSource\") || exit \$?; bash -c \"\$script\"'";

  // ct/vm entrypoints own creation and always run on the node, even where
  // execute_in describes the resulting guest rather than the entrypoint.
  bool get allowsGuest =>
      !RegExp(r'/blob/[^/]+/(ct|vm|turnkey)/').hasMatch(source.path) &&
      (entry.executesOn.contains('lxc') ||
          (entry.executesOn.isEmpty &&
              entry.target == ScriptTarget.guestAddon));

  String get effects => switch (entry.target) {
    ScriptTarget.createLxc =>
      'The upstream script creates and configures an LXC. Choose its resources and startup options in the terminal prompts.',
    ScriptTarget.createVm =>
      'The upstream script creates and configures a VM. Choose its resources and startup options in the terminal prompts.',
    ScriptTarget.guestAddon =>
      'The upstream script installs or changes software on your selected target. Follow its prompts in the terminal.',
    ScriptTarget.host =>
      'The upstream script changes the selected host. Follow its prompts and review any service or reboot changes.',
    ScriptTarget.unknown =>
      'The upstream script runs on your selected target. Review its source and follow its prompts in the terminal.',
  };
}
