import '../domain/notification_history.dart';

String categoryLabel(NoticeCategory category) => switch (category) {
  NoticeCategory.connection => 'Connection',
  NoticeCategory.resources => 'Resources',
  NoticeCategory.operations => 'Power actions',
  NoticeCategory.backups => 'Backups',
};

String severityLabel(NoticeSeverity severity) => switch (severity) {
  NoticeSeverity.information => 'Information',
  NoticeSeverity.warning => 'Warning',
  NoticeSeverity.critical => 'Critical',
};

String localTime(DateTime time) => time.toLocal().toString().split('.').first;
