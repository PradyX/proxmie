///
/// Generated file. Do not edit.
///
// coverage:ignore-file
// ignore_for_file: type=lint, unused_import
// dart format off

part of 'strings.g.dart';

// Path: <root>
typedef TranslationsEn = Translations; // ignore: unused_element
class Translations with BaseTranslations<AppLocale, Translations> {
	/// Returns the current translations of the given [context].
	///
	/// Usage:
	/// final t = Translations.of(context);
	static Translations of(BuildContext context) => InheritedLocaleData.of<AppLocale, Translations>(context).translations;

	/// You can call this constructor and build your own translation instance of this locale.
	/// Constructing via the enum [AppLocale.build] is preferred.
	Translations({Map<String, Node>? overrides, PluralResolver? cardinalResolver, PluralResolver? ordinalResolver, TranslationMetadata<AppLocale, Translations>? meta})
		: assert(overrides == null, 'Set "translation_overrides: true" in order to enable this feature.'),
		  $meta = meta ?? TranslationMetadata(
		    locale: AppLocale.en,
		    overrides: overrides ?? {},
		    cardinalResolver: cardinalResolver,
		    ordinalResolver: ordinalResolver,
		  ) {
		$meta.setFlatMapFunction(_flatMapFunction);
	}

	/// Metadata for the translations of <en>.
	@override final TranslationMetadata<AppLocale, Translations> $meta;

	/// Access flat map
	dynamic operator[](String key) => $meta.getTranslation(key);

	late final Translations _root = this; // ignore: unused_field

	Translations $copyWith({TranslationMetadata<AppLocale, Translations>? meta}) => Translations(meta: meta ?? this.$meta);

	// Translations
	late final TranslationsNotificationsEn notifications = TranslationsNotificationsEn._(_root);
	late final TranslationsLoginEn login = TranslationsLoginEn._(_root);
	late final TranslationsHomeEn home = TranslationsHomeEn._(_root);
	late final TranslationsCommonEn common = TranslationsCommonEn._(_root);
	late final TranslationsAppearanceEn appearance = TranslationsAppearanceEn._(_root);
	late final TranslationsGuestManagementEn guestManagement = TranslationsGuestManagementEn._(_root);
}

// Path: notifications
class TranslationsNotificationsEn {
	TranslationsNotificationsEn._(this._root);

	final Translations _root; // ignore: unused_field

	// Translations

	/// en: 'Notifications · $count unread events'
	String unreadTooltip({required Object count}) => 'Notifications · ${count} unread events';

	/// en: 'The bell shows current issues, or unread history when nothing needs attention. Reading history does not resolve a current issue.'
	String get bellExplanation => 'The bell shows current issues, or unread history when nothing needs attention. Reading history does not resolve a current issue.';

	/// en: 'Events observed on this device during foreground or enabled background checks. Gaps between checks mean this is not a complete server event log.'
	String get historyExplanation => 'Events observed on this device during foreground or enabled background checks. Gaps between checks mean this is not a complete server event log.';

	/// en: 'Receive system alerts for new observed events. Enable background monitoring below to check while the app is closed. Existing history is not replayed; server names and resource details stay inside Proxmie.'
	String get deliveryExplanation => 'Receive system alerts for new observed events. Enable background monitoring below to check while the app is closed. Existing history is not replayed; server names and resource details stay inside Proxmie.';

	/// en: 'System alerts'
	String get systemAlerts => 'System alerts';

	/// en: 'On for new events. Background checks, quiet hours, severity and category rules determine when alerts arrive.'
	String get alertsOn => 'On for new events. Background checks, quiet hours, severity and category rules determine when alerts arrive.';

	/// en: 'Open Android notification settings'
	String get androidSettings => 'Open Android notification settings';

	/// en: 'Last background check: $time · $result'
	String lastCheck({required Object time, required Object result}) => 'Last background check: ${time} · ${result}';

	/// en: 'No background check has been recorded yet.'
	String get noChecks => 'No background check has been recorded yet.';

	/// en: 'Check now'
	String get checkNow => 'Check now';

	/// en: 'Refresh check status'
	String get refreshStatus => 'Refresh check status';

	/// en: 'Background check requested. Android will run it when network access is available; refresh the status to see the result.'
	String get checkRequested => 'Background check requested. Android will run it when network access is available; refresh the status to see the result.';

	/// en: 'Monitoring enabled; Android notification permission is blocked.'
	String get permissionBlocked => 'Monitoring enabled; Android notification permission is blocked.';

	/// en: 'Server and backup tasks checked'
	String get checkSucceeded => 'Server and backup tasks checked';

	/// en: 'Checked with limited backup visibility'
	String get checkPartial => 'Checked with limited backup visibility';

	/// en: 'Sign-in needed; open the connection settings'
	String get checkSignIn => 'Sign-in needed; open the connection settings';

	/// en: 'Server unreachable from this device'
	String get checkUnreachable => 'Server unreachable from this device';

	/// en: 'Notification settings or history need attention'
	String get checkSettings => 'Notification settings or history need attention';

	/// en: 'Check could not finish; try Check now'
	String get checkFailed => 'Check could not finish; try Check now';

	/// en: 'The last check status could not be read. Refresh the status to try again.'
	String get checkStatusUnavailable => 'The last check status could not be read. Refresh the status to try again.';

	/// en: 'Status: Background scheduling needs attention. Try enabling monitoring again.'
	String get schedulingUnavailable => 'Status: Background scheduling needs attention. Try enabling monitoring again.';

	/// en: 'Successful backup results'
	String get backupResults => 'Successful backup results';

	/// en: 'Include completed successful backups even with a warning/failure filter. Category mutes and quiet hours still apply.'
	String get backupResultsHint => 'Include completed successful backups even with a warning/failure filter. Category mutes and quiet hours still apply.';

	/// en: 'Event history and delivery'
	String get historyTitle => 'Event history and delivery';

	/// en: 'Foreground reads and enabled background checks record new events using these rules. Events suppressed by quiet hours, severity or category remain in History. Healthy checks do not send routine alerts.'
	String get historyPreferencesExplanation => 'Foreground reads and enabled background checks record new events using these rules. Events suppressed by quiet hours, severity or category remain in History. Healthy checks do not send routine alerts.';
}

// Path: login
class TranslationsLoginEn {
	TranslationsLoginEn._(this._root);

	final Translations _root; // ignore: unused_field

	// Translations

	/// en: 'Welcome Back'
	String get welcome => 'Welcome Back';

	/// en: 'Sign in to continue'
	String get subtitle => 'Sign in to continue';

	/// en: 'Username'
	String get username => 'Username';

	/// en: 'Password'
	String get password => 'Password';

	/// en: 'Sign In'
	String get signIn => 'Sign In';

	/// en: 'Forgot Password?'
	String get forgotPassword => 'Forgot Password?';

	/// en: 'Login via OTP'
	String get loginOtp => 'Login via OTP';

	/// en: 'Create Account'
	String get createAccount => 'Create Account';

	/// en: 'Don't have an account? '
	String get noAccountLabel => 'Don\'t have an account? ';

	/// en: 'Email or Phone is required'
	String get emailOrPhoneRequired => 'Email or Phone is required';

	/// en: 'Password is required'
	String get passwordRequired => 'Password is required';
}

// Path: home
class TranslationsHomeEn {
	TranslationsHomeEn._(this._root);

	final Translations _root; // ignore: unused_field

	// Translations

	/// en: 'Home'
	String get title => 'Home';

	/// en: 'Settings'
	String get settings => 'Settings';

	/// en: 'Logout'
	String get logout => 'Logout';
}

// Path: common
class TranslationsCommonEn {
	TranslationsCommonEn._(this._root);

	final Translations _root; // ignore: unused_field

	// Translations

	/// en: 'Error'
	String get error => 'Error';

	/// en: 'Success'
	String get success => 'Success';

	/// en: 'Close'
	String get close => 'Close';

	/// en: 'OK'
	String get ok => 'OK';

	/// en: 'Yes'
	String get yes => 'Yes';

	/// en: 'No'
	String get no => 'No';
}

// Path: appearance
class TranslationsAppearanceEn {
	TranslationsAppearanceEn._(this._root);

	final Translations _root; // ignore: unused_field

	// Translations

	/// en: 'Appearance'
	String get title => 'Appearance';

	/// en: 'Theme mode'
	String get themeMode => 'Theme mode';

	/// en: 'System'
	String get system => 'System';

	/// en: 'Light'
	String get light => 'Light';

	/// en: 'Dark'
	String get dark => 'Dark';

	/// en: 'Surface style'
	String get surfaceStyle => 'Surface style';

	/// en: 'Solid'
	String get solid => 'Solid';

	/// en: 'Frosted'
	String get frosted => 'Frosted';

	/// en: 'Accent colour'
	String get accentColor => 'Accent colour';

	/// en: 'Interface'
	String get interface => 'Interface';

	/// en: 'Contrast'
	String get contrast => 'Contrast';

	/// en: 'Increase the contrast of colours, text and borders.'
	String get contrastHint => 'Increase the contrast of colours, text and borders.';

	/// en: 'Glass opacity'
	String get glassOpacity => 'Glass opacity';

	/// en: 'Higher values make frosted panels more solid.'
	String get glassOpacityHint => 'Higher values make frosted panels more solid.';

	/// en: 'Choose Frosted to adjust glass opacity.'
	String get glassOpacitySolidHint => 'Choose Frosted to adjust glass opacity.';

	/// en: 'Proxmie (default)'
	String get proxmie => 'Proxmie (default)';

	/// en: 'Green'
	String get green => 'Green';

	/// en: 'Blue'
	String get blue => 'Blue';

	/// en: 'Purple'
	String get purple => 'Purple';

	/// en: 'Teal'
	String get teal => 'Teal';

	/// en: 'Orange'
	String get orange => 'Orange';

	/// en: 'Pink'
	String get pink => 'Pink';

	/// en: 'Amber'
	String get amber => 'Amber';

	/// en: 'Grey'
	String get grey => 'Grey';

	/// en: 'Appearance changed for this session. I couldn’t save the theme mode.'
	String get modeSaveError => 'Appearance changed for this session. I couldn’t save the theme mode.';

	/// en: 'Could not load appearance preferences. Retry to keep your saved choices.'
	String get loadError => 'Could not load appearance preferences. Retry to keep your saved choices.';

	/// en: 'Could not save appearance preferences. Check device storage and try again.'
	String get saveError => 'Could not save appearance preferences. Check device storage and try again.';

	/// en: 'These appearance preferences need a newer app version. Update the app to change them.'
	String get newerVersion => 'These appearance preferences need a newer app version. Update the app to change them.';

	/// en: 'Retry'
	String get retry => 'Retry';
}

// Path: guestManagement
class TranslationsGuestManagementEn {
	TranslationsGuestManagementEn._(this._root);

	final Translations _root; // ignore: unused_field

	// Translations

	/// en: 'Reboot'
	String get reboot => 'Reboot';

	/// en: 'This asks the guest to reboot and can apply pending configuration changes. Its services will be interrupted while it restarts. Proxmie tracks the server task and refreshes its status; if it does not respond, no forced reset is sent.'
	String get rebootWarning => 'This asks the guest to reboot and can apply pending configuration changes. Its services will be interrupted while it restarts. Proxmie tracks the server task and refreshes its status; if it does not respond, no forced reset is sent.';

	/// en: 'Start, request a clean shutdown or reboot. Proxmie checks this exact VM or LXC and waits for the server task result.'
	String get powerDescription => 'Start, request a clean shutdown or reboot. Proxmie checks this exact VM or LXC and waits for the server task result.';

	/// en: 'Backup schedules'
	String get backupSchedules => 'Backup schedules';

	/// en: 'None'
	String get noCompression => 'None';

	/// en: 'Back up now'
	String get backupNow => 'Back up now';

	/// en: 'Destination storage'
	String get destination => 'Destination storage';

	/// en: 'Backup mode'
	String get backupMode => 'Backup mode';

	/// en: 'Compression'
	String get compression => 'Compression';

	/// en: 'Guest ID'
	String get guestId => 'Guest ID';

	/// en: 'Keep existing backups'
	String get keepBackups => 'Keep existing backups';

	/// en: 'Yes'
	String get yes => 'Yes';

	/// en: 'Create an independent backup archive on the chosen storage. This run does not change schedules or prune older archives.'
	String get backupPurpose => 'Create an independent backup archive on the chosen storage. This run does not change schedules or prune older archives.';

	/// en: 'Snapshot mode may briefly freeze filesystems; suspend mode pauses the guest, and stop mode shuts it down for the backup. Proxmox applies the guest’s configured backup exclusions. A successful task does not prove the archive can be restored.'
	String get backupWarning => 'Snapshot mode may briefly freeze filesystems; suspend mode pauses the guest, and stop mode shuts it down for the backup. Proxmox applies the guest’s configured backup exclusions. A successful task does not prove the archive can be restored.';

	/// en: 'No active backup destination is visible on this guest’s node.'
	String get noDestinations => 'No active backup destination is visible on this guest’s node.';

	/// en: '$storage · $space GiB available'
	String freeSpace({required Object storage, required Object space}) => '${storage} · ${space} GiB available';

	/// en: 'Refresh snapshots'
	String get refreshSnapshots => 'Refresh snapshots';

	/// en: 'Create snapshot'
	String get createSnapshot => 'Create snapshot';

	/// en: 'Roll back to snapshot'
	String get rollback => 'Roll back to snapshot';

	/// en: 'Snapshots and rollback'
	String get snapshots => 'Snapshots and rollback';

	/// en: 'Snapshot name'
	String get snapshotName => 'Snapshot name';

	/// en: 'Description'
	String get description => 'Description';

	/// en: 'Remain stopped after rollback'
	String get remainStopped => 'Remain stopped after rollback';

	/// en: 'Snapshots capture guest disks and settings on their current storage. They are not independent backups and do not protect against storage failure. These snapshots do not include RAM.'
	String get snapshotPurpose => 'Snapshots capture guest disks and settings on their current storage. They are not independent backups and do not protect against storage failure. These snapshots do not include RAM.';

	/// en: 'This guest or its storage did not confirm snapshot support. Existing snapshots remain visible when permitted.'
	String get unsupportedSnapshots => 'This guest or its storage did not confirm snapshot support. Existing snapshots remain visible when permitted.';

	/// en: 'All disk and configuration changes since this snapshot will be lost. Services will be interrupted and the guest will remain stopped. Start it again when ready. Stored backup archives are unaffected.'
	String get rollbackWarning => 'All disk and configuration changes since this snapshot will be lost. Services will be interrupted and the guest will remain stopped. Start it again when ready. Stored backup archives are unaffected.';

	/// en: 'Snapshot operation is incomplete; rollback is unavailable.'
	String get incompleteSnapshot => 'Snapshot operation is incomplete; rollback is unavailable.';

	/// en: 'No snapshots were returned for this guest.'
	String get noSnapshots => 'No snapshots were returned for this guest.';

	/// en: 'Guest'
	String get selectGuest => 'Guest';

	/// en: 'Backups and recovery'
	String get backupPage => 'Backups and recovery';

	/// en: 'Guest snapshots, stored backups, recovery and server-owned schedules.'
	String get backupPageHint => 'Guest snapshots, stored backups, recovery and server-owned schedules.';

	/// en: 'Browse stored backups and restore'
	String get storedBackups => 'Browse stored backups and restore';

	/// en: 'Guest configuration'
	String get title => 'Guest configuration';

	/// en: 'Read current configuration'
	String get load => 'Read current configuration';

	/// en: 'Refresh configuration'
	String get refresh => 'Refresh configuration';

	/// en: 'Reading guest configuration…'
	String get loading => 'Reading guest configuration…';

	/// en: 'Name'
	String get name => 'Name';

	/// en: 'CPU cores'
	String get cores => 'CPU cores';

	/// en: 'Memory (MiB)'
	String get memory => 'Memory (MiB)';

	/// en: 'Tags (separated by semicolons)'
	String get tags => 'Tags (separated by semicolons)';

	/// en: 'Startup settings (order, up and down delays)'
	String get startup => 'Startup settings (order, up and down delays)';

	/// en: 'Start at boot'
	String get onboot => 'Start at boot';

	/// en: 'Review changes'
	String get save => 'Review changes';

	/// en: 'Grow disk'
	String get grow => 'Grow disk';

	/// en: 'Disk'
	String get disk => 'Disk';

	/// en: 'New total size (GiB)'
	String get size => 'New total size (GiB)';

	/// en: 'Disk growth cannot be undone here. VM partitions and filesystems may need to be expanded inside the guest.'
	String get growthWarning => 'Disk growth cannot be undone here. VM partitions and filesystems may need to be expanded inside the guest.';

	/// en: 'Changes pending until a guest restart: $fields'
	String pending({required Object fields}) => 'Changes pending until a guest restart: ${fields}';

	/// en: 'Review $action'
	String review({required Object action}) => 'Review ${action}';

	/// en: '$name · $kind $id on $node'
	String target({required Object name, required Object kind, required Object id, required Object node}) => '${name} · ${kind} ${id} on ${node}';

	/// en: '$field: $before → $after'
	String change({required Object field, required Object before, required Object after}) => '${field}: ${before} → ${after}';

	/// en: 'Cancel'
	String get cancel => 'Cancel';

	/// en: 'Confirm once'
	String get confirm => 'Confirm once';

	/// en: 'Guest operations'
	String get result => 'Guest operations';

	/// en: 'Check outcome'
	String get check => 'Check outcome';

	/// en: 'Mark reviewed in Proxmox'
	String get resolve => 'Mark reviewed in Proxmox';

	/// en: 'Only continue after checking the guest and task in Proxmox. This releases the local operation reservation; it does not confirm success.'
	String get resolveWarning => 'Only continue after checking the guest and task in Proxmox. This releases the local operation reservation; it does not confirm success.';

	/// en: 'Your sign-in cannot change these guest settings.'
	String get noPermission => 'Your sign-in cannot change these guest settings.';

	/// en: 'Save configuration'
	String get edit => 'Save configuration';

	/// en: 'Grow guest disk'
	String get growAction => 'Grow guest disk';

	/// en: 'The operation could not be prepared. Refresh the guest and try again.'
	String get failed => 'The operation could not be prepared. Refresh the guest and try again.';

	/// en: '$action · $state'
	String state({required Object action, required Object state}) => '${action} · ${state}';

	/// en: 'Accepted by the server. Waiting for the verified result.'
	String get applying => 'Accepted by the server. Waiting for the verified result.';

	/// en: 'Verified by server readback.'
	String get applied => 'Verified by server readback.';
}

/// The flat map containing all translations for locale <en>.
/// Only for edge cases! For simple maps, use the map function of this library.
///
/// The Dart AOT compiler has issues with very large switch statements,
/// so the map is split into smaller functions (512 entries each).
extension on Translations {
	dynamic _flatMapFunction(String path) {
		return switch (path) {
			'notifications.unreadTooltip' => ({required Object count}) => 'Notifications · ${count} unread events',
			'notifications.bellExplanation' => 'The bell shows current issues, or unread history when nothing needs attention. Reading history does not resolve a current issue.',
			'notifications.historyExplanation' => 'Events observed on this device during foreground or enabled background checks. Gaps between checks mean this is not a complete server event log.',
			'notifications.deliveryExplanation' => 'Receive system alerts for new observed events. Enable background monitoring below to check while the app is closed. Existing history is not replayed; server names and resource details stay inside Proxmie.',
			'notifications.systemAlerts' => 'System alerts',
			'notifications.alertsOn' => 'On for new events. Background checks, quiet hours, severity and category rules determine when alerts arrive.',
			'notifications.androidSettings' => 'Open Android notification settings',
			'notifications.lastCheck' => ({required Object time, required Object result}) => 'Last background check: ${time} · ${result}',
			'notifications.noChecks' => 'No background check has been recorded yet.',
			'notifications.checkNow' => 'Check now',
			'notifications.refreshStatus' => 'Refresh check status',
			'notifications.checkRequested' => 'Background check requested. Android will run it when network access is available; refresh the status to see the result.',
			'notifications.permissionBlocked' => 'Monitoring enabled; Android notification permission is blocked.',
			'notifications.checkSucceeded' => 'Server and backup tasks checked',
			'notifications.checkPartial' => 'Checked with limited backup visibility',
			'notifications.checkSignIn' => 'Sign-in needed; open the connection settings',
			'notifications.checkUnreachable' => 'Server unreachable from this device',
			'notifications.checkSettings' => 'Notification settings or history need attention',
			'notifications.checkFailed' => 'Check could not finish; try Check now',
			'notifications.checkStatusUnavailable' => 'The last check status could not be read. Refresh the status to try again.',
			'notifications.schedulingUnavailable' => 'Status: Background scheduling needs attention. Try enabling monitoring again.',
			'notifications.backupResults' => 'Successful backup results',
			'notifications.backupResultsHint' => 'Include completed successful backups even with a warning/failure filter. Category mutes and quiet hours still apply.',
			'notifications.historyTitle' => 'Event history and delivery',
			'notifications.historyPreferencesExplanation' => 'Foreground reads and enabled background checks record new events using these rules. Events suppressed by quiet hours, severity or category remain in History. Healthy checks do not send routine alerts.',
			'login.welcome' => 'Welcome Back',
			'login.subtitle' => 'Sign in to continue',
			'login.username' => 'Username',
			'login.password' => 'Password',
			'login.signIn' => 'Sign In',
			'login.forgotPassword' => 'Forgot Password?',
			'login.loginOtp' => 'Login via OTP',
			'login.createAccount' => 'Create Account',
			'login.noAccountLabel' => 'Don\'t have an account? ',
			'login.emailOrPhoneRequired' => 'Email or Phone is required',
			'login.passwordRequired' => 'Password is required',
			'home.title' => 'Home',
			'home.settings' => 'Settings',
			'home.logout' => 'Logout',
			'common.error' => 'Error',
			'common.success' => 'Success',
			'common.close' => 'Close',
			'common.ok' => 'OK',
			'common.yes' => 'Yes',
			'common.no' => 'No',
			'appearance.title' => 'Appearance',
			'appearance.themeMode' => 'Theme mode',
			'appearance.system' => 'System',
			'appearance.light' => 'Light',
			'appearance.dark' => 'Dark',
			'appearance.surfaceStyle' => 'Surface style',
			'appearance.solid' => 'Solid',
			'appearance.frosted' => 'Frosted',
			'appearance.accentColor' => 'Accent colour',
			'appearance.interface' => 'Interface',
			'appearance.contrast' => 'Contrast',
			'appearance.contrastHint' => 'Increase the contrast of colours, text and borders.',
			'appearance.glassOpacity' => 'Glass opacity',
			'appearance.glassOpacityHint' => 'Higher values make frosted panels more solid.',
			'appearance.glassOpacitySolidHint' => 'Choose Frosted to adjust glass opacity.',
			'appearance.proxmie' => 'Proxmie (default)',
			'appearance.green' => 'Green',
			'appearance.blue' => 'Blue',
			'appearance.purple' => 'Purple',
			'appearance.teal' => 'Teal',
			'appearance.orange' => 'Orange',
			'appearance.pink' => 'Pink',
			'appearance.amber' => 'Amber',
			'appearance.grey' => 'Grey',
			'appearance.modeSaveError' => 'Appearance changed for this session. I couldn’t save the theme mode.',
			'appearance.loadError' => 'Could not load appearance preferences. Retry to keep your saved choices.',
			'appearance.saveError' => 'Could not save appearance preferences. Check device storage and try again.',
			'appearance.newerVersion' => 'These appearance preferences need a newer app version. Update the app to change them.',
			'appearance.retry' => 'Retry',
			'guestManagement.reboot' => 'Reboot',
			'guestManagement.rebootWarning' => 'This asks the guest to reboot and can apply pending configuration changes. Its services will be interrupted while it restarts. Proxmie tracks the server task and refreshes its status; if it does not respond, no forced reset is sent.',
			'guestManagement.powerDescription' => 'Start, request a clean shutdown or reboot. Proxmie checks this exact VM or LXC and waits for the server task result.',
			'guestManagement.backupSchedules' => 'Backup schedules',
			'guestManagement.noCompression' => 'None',
			'guestManagement.backupNow' => 'Back up now',
			'guestManagement.destination' => 'Destination storage',
			'guestManagement.backupMode' => 'Backup mode',
			'guestManagement.compression' => 'Compression',
			'guestManagement.guestId' => 'Guest ID',
			'guestManagement.keepBackups' => 'Keep existing backups',
			'guestManagement.yes' => 'Yes',
			'guestManagement.backupPurpose' => 'Create an independent backup archive on the chosen storage. This run does not change schedules or prune older archives.',
			'guestManagement.backupWarning' => 'Snapshot mode may briefly freeze filesystems; suspend mode pauses the guest, and stop mode shuts it down for the backup. Proxmox applies the guest’s configured backup exclusions. A successful task does not prove the archive can be restored.',
			'guestManagement.noDestinations' => 'No active backup destination is visible on this guest’s node.',
			'guestManagement.freeSpace' => ({required Object storage, required Object space}) => '${storage} · ${space} GiB available',
			'guestManagement.refreshSnapshots' => 'Refresh snapshots',
			'guestManagement.createSnapshot' => 'Create snapshot',
			'guestManagement.rollback' => 'Roll back to snapshot',
			'guestManagement.snapshots' => 'Snapshots and rollback',
			'guestManagement.snapshotName' => 'Snapshot name',
			'guestManagement.description' => 'Description',
			'guestManagement.remainStopped' => 'Remain stopped after rollback',
			'guestManagement.snapshotPurpose' => 'Snapshots capture guest disks and settings on their current storage. They are not independent backups and do not protect against storage failure. These snapshots do not include RAM.',
			'guestManagement.unsupportedSnapshots' => 'This guest or its storage did not confirm snapshot support. Existing snapshots remain visible when permitted.',
			'guestManagement.rollbackWarning' => 'All disk and configuration changes since this snapshot will be lost. Services will be interrupted and the guest will remain stopped. Start it again when ready. Stored backup archives are unaffected.',
			'guestManagement.incompleteSnapshot' => 'Snapshot operation is incomplete; rollback is unavailable.',
			'guestManagement.noSnapshots' => 'No snapshots were returned for this guest.',
			'guestManagement.selectGuest' => 'Guest',
			'guestManagement.backupPage' => 'Backups and recovery',
			'guestManagement.backupPageHint' => 'Guest snapshots, stored backups, recovery and server-owned schedules.',
			'guestManagement.storedBackups' => 'Browse stored backups and restore',
			'guestManagement.title' => 'Guest configuration',
			'guestManagement.load' => 'Read current configuration',
			'guestManagement.refresh' => 'Refresh configuration',
			'guestManagement.loading' => 'Reading guest configuration…',
			'guestManagement.name' => 'Name',
			'guestManagement.cores' => 'CPU cores',
			'guestManagement.memory' => 'Memory (MiB)',
			'guestManagement.tags' => 'Tags (separated by semicolons)',
			'guestManagement.startup' => 'Startup settings (order, up and down delays)',
			'guestManagement.onboot' => 'Start at boot',
			'guestManagement.save' => 'Review changes',
			'guestManagement.grow' => 'Grow disk',
			'guestManagement.disk' => 'Disk',
			'guestManagement.size' => 'New total size (GiB)',
			'guestManagement.growthWarning' => 'Disk growth cannot be undone here. VM partitions and filesystems may need to be expanded inside the guest.',
			'guestManagement.pending' => ({required Object fields}) => 'Changes pending until a guest restart: ${fields}',
			'guestManagement.review' => ({required Object action}) => 'Review ${action}',
			'guestManagement.target' => ({required Object name, required Object kind, required Object id, required Object node}) => '${name} · ${kind} ${id} on ${node}',
			'guestManagement.change' => ({required Object field, required Object before, required Object after}) => '${field}: ${before} → ${after}',
			'guestManagement.cancel' => 'Cancel',
			'guestManagement.confirm' => 'Confirm once',
			'guestManagement.result' => 'Guest operations',
			'guestManagement.check' => 'Check outcome',
			'guestManagement.resolve' => 'Mark reviewed in Proxmox',
			'guestManagement.resolveWarning' => 'Only continue after checking the guest and task in Proxmox. This releases the local operation reservation; it does not confirm success.',
			'guestManagement.noPermission' => 'Your sign-in cannot change these guest settings.',
			'guestManagement.edit' => 'Save configuration',
			'guestManagement.growAction' => 'Grow guest disk',
			'guestManagement.failed' => 'The operation could not be prepared. Refresh the guest and try again.',
			'guestManagement.state' => ({required Object action, required Object state}) => '${action} · ${state}',
			'guestManagement.applying' => 'Accepted by the server. Waiting for the verified result.',
			'guestManagement.applied' => 'Verified by server readback.',
			_ => null,
		};
	}
}
