import 'dart:io';
import 'package:path/path.dart' as p;

class CrossProcessLock {
  RandomAccessFile? _file;

  Future<void> acquire() async {
    final dir = Directory.systemTemp;
    final file = File(p.join(dir.path, 'proxmie_history.lock'));
    if (!file.existsSync()) {
      file.createSync(recursive: true);
    }
    _file = await file.open(mode: FileMode.write);
    await _file!.lock(FileLock.exclusive);
  }

  Future<void> release() async {
    try {
      await _file?.unlock();
      await _file?.close();
    } catch (_) {}
    _file = null;
  }
}
