import Cocoa
import FlutterMacOS

@main
class AppDelegate: FlutterAppDelegate {
  static func refreshApplicationIcon() {
    // Read this build's icon directly: Launch Services can retain an older icon
    // for repeatedly rebuilt debug bundles at the same path and bundle ID.
    if let url = Bundle.main.url(forResource: "AppIcon", withExtension: "icns"),
       let icon = NSImage(contentsOf: url) {
      NSApplication.shared.applicationIconImage = icon
    }
  }

  override func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
    return true
  }

  override func applicationSupportsSecureRestorableState(_ app: NSApplication) -> Bool {
    return true
  }
}
