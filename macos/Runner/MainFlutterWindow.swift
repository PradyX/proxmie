import Cocoa
import FlutterMacOS
import UserNotifications

class MainFlutterWindow: NSWindow, UNUserNotificationCenterDelegate {
  private var alertsChannel: FlutterMethodChannel?
  private var alertsEnabled = false
  private var alertsGeneration = -1
  private var launchLink: [String: String]?
  private let categories = ["backups": "Backup activity", "health": "Health",
                            "connection": "Security and connection", "diagnostics": "Diagnostics"]

  override func awakeFromNib() {
    // Update the Dock before engine/plugin startup can wait for Keychain access.
    AppDelegate.refreshApplicationIcon()
    let flutterViewController = FlutterViewController()
    self.contentViewController = flutterViewController
    var windowFrame = frameRect(forContentRect: NSRect(x: 0, y: 0, width: 1280, height: 800))
    if let screen = screen ?? NSScreen.main {
      let available = screen.visibleFrame.insetBy(dx: 16, dy: 16)
      // Fit the decorated window inside the usable screen, including its title bar.
      windowFrame.size.width = min(windowFrame.width, available.width)
      windowFrame.size.height = min(windowFrame.height, available.height)
      windowFrame.origin = NSPoint(x: available.midX - windowFrame.width / 2,
                                   y: available.midY - windowFrame.height / 2)
    }
    setFrame(windowFrame, display: true)
    RegisterGeneratedPlugins(registry: flutterViewController)
    let center = UNUserNotificationCenter.current()
    center.delegate = self
    let channel = FlutterMethodChannel(name: "proxmie/system_alerts", binaryMessenger: flutterViewController.engine.binaryMessenger)
    alertsChannel = channel
    channel.setMethodCallHandler { [weak self] call, result in
      guard let self = self else { result(nil); return }
      let args = call.arguments as? [String: Any] ?? [:]
      switch call.method {
      case "launch": result(self.launchLink); self.launchLink = nil
      case "permission":
        center.getNotificationSettings { settings in
          DispatchQueue.main.async { result(settings.authorizationStatus == .authorized) }
        }
      case "requestPermission":
        center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
          DispatchQueue.main.async { result(granted) }
        }
      case "enable":
        let generation = args["generation"] as? Int ?? -1
        if generation >= self.alertsGeneration {
          self.alertsGeneration = generation
          self.alertsEnabled = args["enabled"] as? Bool == true
          if !self.alertsEnabled {
            center.removeAllPendingNotificationRequests()
            center.removeAllDeliveredNotifications()
          }
        }
        result(nil)
      case "show":
        if self.alertsEnabled, args["generation"] as? Int == self.alertsGeneration,
           let connection = args["connectionId"] as? String,
           let event = args["eventId"] as? String,
           let category = args["category"] as? String,
           self.validLink(connection, event), self.categories[category] != nil {
          self.post(category: category, connection: connection, event: event, result: result)
        } else { result(nil) }
      case "preview": self.post(category: "diagnostics", connection: nil, event: nil, result: result)
      default: result(FlutterMethodNotImplemented)
      }
    }
    super.awakeFromNib()
  }
  private func validLink(_ connection: String, _ event: String) -> Bool {
    connection.range(of: "^server-[a-f0-9]{32}$", options: .regularExpression) != nil &&
      event.range(of: "^event-[a-f0-9]{64}$", options: .regularExpression) != nil
  }
  private func post(category: String, connection: String?, event: String?, result: @escaping FlutterResult) {
    let content = UNMutableNotificationContent()
    content.title = event == nil ? "Proxmie notification preview" : "Proxmie · \(categories[category] ?? "Event")"
    content.body = event == nil ? "Local test only. No server was contacted." : "A new observed event is in your inbox. Open Proxmie to review it."
    content.sound = .default
    if let connection = connection, let event = event {
      content.userInfo = ["connectionId": connection, "eventId": event]
    }
    UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: event ?? "proxmie.preview", content: content, trigger: nil)) { error in
      DispatchQueue.main.async {
        result(error == nil ? nil : FlutterError(code: "unavailable", message: "System delivery is unavailable.", details: nil))
      }
    }
  }
  func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                              withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
    completionHandler([.banner, .sound])
  }
  func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                              withCompletionHandler completionHandler: @escaping () -> Void) {
    let info = response.notification.request.content.userInfo
    if let connection = info["connectionId"] as? String, let event = info["eventId"] as? String, validLink(connection, event) {
      let link = ["connectionId": connection, "eventId": event]
      DispatchQueue.main.async { [weak self] in
        self?.launchLink = link
        self?.alertsChannel?.invokeMethod("open", arguments: link)
      }
    }
    completionHandler()
  }
}
