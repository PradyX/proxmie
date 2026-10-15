import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../../../i18n/strings.g.dart';
import '../../connections/application/live_connection_controller.dart';
import '../application/service_links.dart';
import '../application/service_icons.dart';
import '../domain/service_address.dart';
import '../domain/service_icon.dart';
import '../domain/service_discovery.dart';
import 'service_icon_badge.dart';

/// One service, added or edited. The address starts from the active
/// connection, the port box starts empty with the connection's port standing
/// in, and the name writes itself into the first word of the host until the
/// address is edited by hand — after that it is the user's and nothing
/// rewrites it. The exact URL is shown before anything is stored.
///
/// Editing resumes the same form with the stored address and port prefilled.
/// Deleting is only offered while editing — a new service has nothing to
/// delete.
class ServiceLinkDialog extends ConsumerStatefulWidget {
  const ServiceLinkDialog({super.key, this.link, this.discovered});
  final DiscoveredService? discovered;

  /// The service being edited, or null when adding a new one.
  final ServiceLink? link;

  @override
  ConsumerState<ServiceLinkDialog> createState() => _ServiceLinkDialogState();
}

class _ServiceLinkDialogState extends ConsumerState<ServiceLinkDialog> {
  final _name = TextEditingController();
  final _location = TextEditingController();
  final _port = TextEditingController();
  String _scheme = 'https';
  ServiceEndpoint? _discoveredEndpoint;

  /// The connection's port, opening the add dialog's address while its port
  /// box is empty. Editing pre-fills the box with the stored port instead.
  String _fallbackPort = '';

  /// The connection host's first label (`proxmox`), or null when the host is
  /// an IP literal and there is no word for the name to stand in for.
  String? _connectionPrefix;

  /// True once the user writes in the address box: from then on it is theirs,
  /// and later name edits never rewrite it.
  bool _addressTouched = false;

  /// Guards the location listener while this dialog writes the address.
  bool _rewritingLocation = false;
  ServiceIconEntry? _icon;
  ServiceIconVariant _iconVariant = ServiceIconVariant.base;
  bool _iconPickedByHand = false;
  bool _iconBusy = false;
  String? _iconNote;
  String? _error;
  String _iconQuery = '';
  int _iconRequest = 0;

  bool get _editing => widget.link != null;

  @override
  void initState() {
    super.initState();
    final link = widget.link;
    final address = link == null
        ? widget.discovered == null
              ? _connectionAddress()
              : ServiceAddress.fromUrl(
                  widget.discovered!.endpoint.uri.toString(),
                )
        : ServiceAddress.fromUrl(link.url);
    if (address != null) {
      _scheme = address.scheme;
      _location.text = address.location;
      if (link == null && widget.discovered == null) {
        _fallbackPort = address.port;
        _connectionPrefix = ServiceAddress.hostPrefix(address.location);
      } else {
        _port.text = address.port;
      }
    }
    if (widget.discovered != null && link == null) {
      _discoveredEndpoint = widget.discovered!.endpoint;
      _port.text = '${widget.discovered!.endpoint.port}';
      _name.text = widget.discovered!.label;
      _iconQuery = _name.text;
      _addressTouched = true;
    }
    if (link != null) {
      _name.text = link.label;
      _iconQuery = link.label;
      // The stored icon is the user's own choice: nothing replaces it while
      // the form is open unless they pick something else.
      _iconPickedByHand = true;
      _adoptStoredIcon();
    }
    _name.addListener(_onNameChanged);
    _location.addListener(_onLocationChanged);
  }

  ServiceAddress? _connectionAddress() {
    final saved = ref.read(liveConnectionProvider).saved;
    return saved == null ? null : ServiceAddress.fromUrl(saved.primary.url);
  }

  void _selectDiscoveredEndpoint(ServiceEndpoint? endpoint) {
    if (endpoint == null) return;
    final address = ServiceAddress.fromUrl(endpoint.uri.toString())!;
    setState(() {
      _discoveredEndpoint = endpoint;
      _scheme = endpoint.scheme;
      _location.text = address.location;
      _port.text = '${endpoint.port}';
      _addressTouched = true;
    });
  }

  /// Shows the icon the edited service already stores. The catalog loads
  /// asynchronously, so this is also retried while the form is on screen.
  void _adoptStoredIcon() {
    final slug = widget.link?.icon;
    if (slug == null || _icon != null) return;
    final entry = ref.read(serviceIconLibraryProvider).catalog?[slug];
    if (entry == null) return;
    _icon = entry;
    _iconVariant = widget.link!.iconVariant;
  }

  @override
  void dispose() {
    _name.removeListener(_onNameChanged);
    _location.removeListener(_onLocationChanged);
    _name.dispose();
    _location.dispose();
    _port.dispose();
    super.dispose();
  }

  ServiceAddress get _address => ServiceAddress(
    scheme: _scheme,
    location: _location.text,
    port: _port.text,
  );

  /// What the preview shows and Add stores: the fields as typed, with the
  /// connection's port standing in while the add dialog's port box is empty.
  ServiceAddress get _effectiveAddress {
    final address = _address;
    if (_editing || _port.text.trim().isNotEmpty) return address;
    return address.copyWith(port: _fallbackPort);
  }

  List<ServiceIconEntry> get _suggestions => ref
      .read(serviceIconLibraryProvider.notifier)
      .search(_iconQuery, limit: 6);

  void _onNameChanged() {
    _iconQuery = _name.text;
    _followNameIntoAddress();
    setState(() {});
    if (_iconPickedByHand) return;
    final match = ref
        .read(serviceIconLibraryProvider.notifier)
        .exactMatch(_name.text);
    if (match != null) unawaited(_choose(match, automatic: true));
  }

  /// The add dialog's address follows the name — `proxmox.example` becomes
  /// `jellyfin.example` — until the user edits the address by hand, which
  /// freezes it for the rest of the dialog. An empty name restores the
  /// connection's own first label; a host with no label (IP literals) is
  /// never rewritten.
  void _followNameIntoAddress() {
    if (_editing || _addressTouched) return;
    final connectionPrefix = _connectionPrefix;
    if (connectionPrefix == null) return;
    final label =
        ServiceAddress.hostLabelFromName(_name.text) ?? connectionPrefix;
    final swapped = ServiceAddress.withHostPrefix(_location.text, label);
    if (swapped == null || swapped == _location.text) return;
    _rewritingLocation = true;
    _location.text = swapped;
    _location.selection = TextSelection.collapsed(offset: swapped.length);
    _rewritingLocation = false;
  }

  /// Pasting a whole URL is a common way to add a service: split it into the
  /// fields instead of keeping a half-typed address. Any write that is not
  /// this dialog's own name-follow counts as the user's: the address is
  /// theirs from then on.
  void _onLocationChanged() {
    if (_rewritingLocation) return;
    _addressTouched = true;
    final parsed = ServiceAddress.fromUrl(_location.text);
    if (parsed == null || _location.text == parsed.location) {
      setState(() {});
      return;
    }
    setState(() {
      _scheme = parsed.scheme;
      _location.text = parsed.location;
      _port.text = parsed.port;
    });
  }

  Future<void> _choose(ServiceIconEntry entry, {bool automatic = false}) async {
    final request = ++_iconRequest;
    final variant = entry.preferredVariant(
      darkSurface: Theme.of(context).brightness == Brightness.dark,
    );
    setState(() {
      _icon = entry;
      _iconVariant = variant;
      _iconBusy = true;
      _iconNote = null;
      if (!automatic) _iconPickedByHand = true;
    });
    final stored = await ref
        .read(serviceIconLibraryProvider.notifier)
        .acquire(entry, variant);
    if (!mounted || request != _iconRequest) return;
    setState(() {
      _iconBusy = false;
      if (!stored) {
        // An icon that is not on this device is never claimed by the link.
        _icon = null;
        _iconNote =
            'That icon couldn’t be downloaded. Check your connection and tap '
            'it again — the service can be saved without it.';
      }
    });
  }

  void _clearIcon() {
    _iconRequest++;
    setState(() {
      _icon = null;
      _iconNote = null;
      _iconPickedByHand = true;
      _iconBusy = false;
    });
  }

  Future<void> _browse() async {
    final chosen = await showDialog<ServiceIconEntry>(
      context: context,
      builder: (_) => _BrowseIconsDialog(initialQuery: _name.text),
    );
    if (chosen != null) await _choose(chosen);
  }

  void _delete() {
    final link = widget.link;
    if (link == null) return;
    Navigator.of(context).pop();
    ref.read(serviceLinksProvider.notifier).remove(link.id);
  }

  void _submit() {
    if (widget.discovered != null &&
        ref.read(liveConnectionProvider).saved?.id !=
            widget.discovered!.guest.connectionId) {
      setState(
        () => _error =
            'The server changed. Discover services again on the selected server.',
      );
      return;
    }
    final label = _name.text;
    final url = _effectiveAddress.url;
    setState(() {
      if (label.trim().isEmpty) {
        _error = 'Enter a name for the service.';
        return;
      }
      if (label.length > 60) {
        _error = 'Keep the name under 60 characters.';
        return;
      }
      if (url == null) {
        final port = _port.text.trim();
        _error = port.isNotEmpty && int.tryParse(port) != null
            ? 'Use a port between 1 and 65535, or leave it empty.'
            : 'Enter the address where the service runs, e.g. media.lan or '
                  '192.168.1.7.';
        return;
      }
      if (ServiceLink.parse(
            label: label,
            url: url,
            icon: _icon?.slug,
            iconVariant: _iconVariant,
          ) ==
          null) {
        _error =
            'That address cannot be opened. Use an http:// or https:// '
            'hostname or IP address.';
        return;
      }
      _error = null;
    });
    if (_error != null || url == null) return;
    Navigator.of(context).pop();
    final notifier = ref.read(serviceLinksProvider.notifier);
    final link = widget.link;
    if (link == null) {
      notifier.add(
        label: label,
        url: url,
        icon: _icon?.slug,
        iconVariant: _iconVariant,
      );
      return;
    }
    notifier.update(
      id: link.id,
      label: label,
      url: url,
      icon: _icon?.slug,
      iconVariant: _iconVariant,
    );
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final library = ref.watch(serviceIconLibraryProvider);
    // The catalog may arrive after the dialog opened; the stored icon is
    // adopted on the first build that can resolve it.
    _adoptStoredIcon();
    final url = _effectiveAddress.url;
    return AlertDialog(
      title: Text(_editing ? 'Edit service' : 'Add a service'),
      content: SizedBox(
        width: 420,
        child: SingleChildScrollView(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            mainAxisSize: MainAxisSize.min,
            children: [
              TextField(
                key: const Key('service-link-name'),
                controller: _name,
                autofocus: !_editing,
                decoration: const InputDecoration(
                  labelText: 'Name',
                  hintText: 'Jellyfin',
                ),
              ),
              const SizedBox(height: 16),
              _iconRow(theme, library),
              if (_iconNote != null) ...[
                const SizedBox(height: 8),
                Text(
                  _iconNote!,
                  key: const Key('service-link-icon-note'),
                  style: theme.textTheme.bodySmall,
                ),
              ],
              const SizedBox(height: 12),
              _suggestionsRow(theme),
              const SizedBox(height: 8),
              _schemeRow(theme),
              const SizedBox(height: 12),
              if (!_editing &&
                  (widget.discovered?.endpoints.length ?? 0) > 1) ...[
                DropdownButtonFormField<ServiceEndpoint>(
                  key: const Key('service-discovered-address'),
                  initialValue: _discoveredEndpoint,
                  isExpanded: true,
                  itemHeight: null,
                  decoration: InputDecoration(
                    labelText: t.serviceDiscovery.discoveredAddress,
                    helperText: t.serviceDiscovery.chooseAddress,
                    helperMaxLines: 3,
                  ),
                  selectedItemBuilder: (context) => [
                    for (final endpoint in widget.discovered!.endpoints)
                      Text(
                        endpoint.host,
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                      ),
                  ],
                  items: [
                    for (final endpoint in widget.discovered!.endpoints)
                      DropdownMenuItem(
                        value: endpoint,
                        child: Text(endpoint.host),
                      ),
                  ],
                  onChanged: _selectDiscoveredEndpoint,
                ),
                const SizedBox(height: 12),
              ],
              if (_discoveredEndpoint?.verified == false) ...[
                Text(
                  t.serviceDiscovery.unverifiedAddress,
                  key: const Key('service-discovered-address-warning'),
                  style: TextStyle(color: theme.colorScheme.error),
                ),
                const SizedBox(height: 12),
              ],
              TextField(
                key: const Key('service-link-url'),
                controller: _location,
                keyboardType: TextInputType.url,
                decoration: InputDecoration(
                  labelText: 'Address',
                  hintText: 'media.lan',
                  helperText: widget.discovered != null
                      ? t.serviceDiscovery.addressHint
                      : 'Starts as your connection address. Edit it if the '
                            'service runs elsewhere.',
                  helperMaxLines: 2,
                ),
              ),
              const SizedBox(height: 12),
              TextField(
                key: const Key('service-link-port'),
                controller: _port,
                keyboardType: TextInputType.number,
                onChanged: (_) => setState(() {}),
                decoration: InputDecoration(
                  labelText: 'Port',
                  hintText: '8096',
                  helperText: _fallbackPort.isEmpty
                      ? 'The port the service listens on. Leave it empty for '
                            'the default http or https port.'
                      : 'The port the service listens on. Leave it empty to '
                            'keep your connection\'s port ($_fallbackPort).',
                  helperMaxLines: 2,
                ),
              ),
              const SizedBox(height: 16),
              Text('Opens', style: theme.textTheme.labelLarge),
              const SizedBox(height: 4),
              Text(
                url ?? 'Enter an address to see the exact URL.',
                key: const Key('service-link-preview'),
                style: theme.textTheme.bodyMedium?.copyWith(
                  color: theme.colorScheme.onSurfaceVariant,
                ),
              ),
              if (_error != null) ...[
                const SizedBox(height: 12),
                Text(
                  _error!,
                  key: const Key('service-link-error'),
                  style: TextStyle(color: theme.colorScheme.error),
                ),
              ],
            ],
          ),
        ),
      ),
      actions: [
        if (_editing)
          TextButton(
            key: const Key('service-link-delete'),
            style: TextButton.styleFrom(
              foregroundColor: theme.colorScheme.error,
            ),
            onPressed: _delete,
            child: const Text('Delete'),
          ),
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Cancel'),
        ),
        FilledButton(
          key: const Key('service-link-submit'),
          onPressed: _iconBusy ? null : _submit,
          child: Text(_editing ? 'Save changes' : 'Add service'),
        ),
      ],
    );
  }

  Widget _iconRow(ThemeData theme, ServiceIconLibrary library) {
    final icon = _icon;
    final status = icon == null
        ? 'Name the service and an icon is matched automatically.'
        : _iconBusy
        ? 'Fetching ${icon.title}…'
        : '${icon.title} icon ready';
    return Row(
      children: [
        ServiceIconBadge(
          bytes: library.bytesFor(icon?.slug, _iconVariant),
          label: _name.text,
          variant: _iconVariant,
          size: 48,
        ),
        const SizedBox(width: 12),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                icon?.title ?? 'Icon',
                key: const Key('service-link-icon-name'),
                style: theme.textTheme.titleSmall,
              ),
              const SizedBox(height: 2),
              Text(
                library.degraded
                    ? 'Icons are unavailable here; tiles use the first letter.'
                    : status,
                style: theme.textTheme.bodySmall?.copyWith(
                  color: theme.colorScheme.onSurfaceVariant,
                ),
              ),
            ],
          ),
        ),
        if (_iconBusy)
          const Padding(
            padding: EdgeInsets.symmetric(horizontal: 8),
            child: SizedBox(
              width: 18,
              height: 18,
              child: CircularProgressIndicator(strokeWidth: 2),
            ),
          ),
        IconButton(
          key: const Key('service-link-icon-browse'),
          tooltip: 'Browse icons',
          icon: const Icon(Icons.search),
          onPressed: library.degraded ? null : _browse,
        ),
        if (icon != null)
          IconButton(
            key: const Key('service-link-icon-clear'),
            tooltip: 'No icon',
            icon: const Icon(Icons.close),
            onPressed: _clearIcon,
          ),
      ],
    );
  }

  Widget _suggestionsRow(ThemeData theme) {
    final suggestions = _suggestions;
    // Kept visible after a failed download too, so tapping the icon again is
    // always one tap away.
    if (suggestions.isEmpty) return const SizedBox.shrink();
    return Wrap(
      spacing: 8,
      runSpacing: 8,
      children: [
        for (final entry in suggestions)
          ChoiceChip(
            key: Key('service-link-icon-${entry.slug}'),
            label: Text(entry.title),
            selected: entry.slug == _icon?.slug,
            onSelected: (_) => _choose(entry),
          ),
      ],
    );
  }

  Widget _schemeRow(ThemeData theme) => Wrap(
    crossAxisAlignment: WrapCrossAlignment.center,
    spacing: 12,
    runSpacing: 8,
    children: [
      Text('Scheme', style: theme.textTheme.labelLarge),
      SegmentedButton<String>(
        key: const Key('service-link-scheme'),
        segments: [
          for (final scheme in ServiceAddress.schemes)
            ButtonSegment(value: scheme, label: Text(scheme)),
        ],
        selected: {_scheme},
        showSelectedIcon: false,
        onSelectionChanged: (selection) =>
            setState(() => _scheme = selection.single),
      ),
    ],
  );
}

/// A name-based icon search over the bundled dashboardicons.com catalog. No
/// network: only the icon that gets picked is downloaded afterwards.
class _BrowseIconsDialog extends ConsumerStatefulWidget {
  const _BrowseIconsDialog({required this.initialQuery});

  final String initialQuery;

  @override
  ConsumerState<_BrowseIconsDialog> createState() => _BrowseIconsDialogState();
}

class _BrowseIconsDialogState extends ConsumerState<_BrowseIconsDialog> {
  late final TextEditingController _query = TextEditingController(
    text: widget.initialQuery,
  );

  @override
  void dispose() {
    _query.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final library = ref.watch(serviceIconLibraryProvider);
    final results = ref
        .read(serviceIconLibraryProvider.notifier)
        .search(_query.text, limit: 40);
    return AlertDialog(
      title: const Text('Choose an icon'),
      content: SizedBox(
        width: 420,
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxHeight: 380),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              TextField(
                key: const Key('service-link-icon-search'),
                controller: _query,
                autofocus: true,
                onChanged: (_) => setState(() {}),
                decoration: const InputDecoration(
                  labelText: 'Search icons',
                  hintText: 'Jellyfin, Plex, Home Assistant…',
                  helperText:
                      'Icons from dashboardicons.com, searched on this device.',
                  helperMaxLines: 2,
                ),
              ),
              const SizedBox(height: 12),
              if (library.catalog == null)
                Text(
                  library.ready
                      ? 'The icon catalog is unavailable in this build.'
                      : 'Loading icons…',
                )
              else if (results.isEmpty)
                const Text('No match. Try the name the project uses.')
              else
                Expanded(
                  child: ListView.builder(
                    itemCount: results.length,
                    itemBuilder: (context, index) {
                      final entry = results[index];
                      return ListTile(
                        key: Key('service-icon-result-${entry.slug}'),
                        dense: true,
                        leading: const Icon(Icons.image_outlined),
                        title: Text(entry.title),
                        subtitle: Text(entry.slug),
                        onTap: () => Navigator.of(context).pop(entry),
                      );
                    },
                  ),
                ),
            ],
          ),
        ),
      ),
      actions: [
        TextButton(
          onPressed: () => Navigator.of(context).pop(),
          child: const Text('Cancel'),
        ),
      ],
    );
  }
}
