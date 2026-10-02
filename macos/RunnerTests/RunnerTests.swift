import Cocoa
import FlutterMacOS
import Security
import XCTest

class RunnerTests: XCTestCase {

  func testConnectionKeychainRoundTripWithLocalSigning() {
    // Exercise the connection store's login Keychain namespace in the sandboxed
    // application host. Use a unique synthetic item and never read existing keys.
    // Data Protection Keychain is intentionally omitted, as in MacOsOptions.
    let query: [CFString: Any] = [
      kSecClass: kSecClassGenericPassword,
      kSecAttrService: "proxmie.connections.v1",
      kSecAttrAccount: "proxmie.validation.\(UUID().uuidString)",
      kSecAttrAccessible: kSecAttrAccessibleWhenUnlocked,
      kSecAttrSynchronizable: false,
    ]
    defer { SecItemDelete(query as CFDictionary) }

    let original = Data("synthetic-validation-value".utf8)
    var write = query
    write[kSecValueData] = original
    XCTAssertEqual(SecItemAdd(write as CFDictionary, nil), errSecSuccess)

    var read = query
    read[kSecReturnData] = true
    read[kSecMatchLimit] = kSecMatchLimitOne
    var result: CFTypeRef?
    XCTAssertEqual(SecItemCopyMatching(read as CFDictionary, &result), errSecSuccess)
    XCTAssertEqual(result as? Data, original)

    let updated = Data("synthetic-updated-value".utf8)
    XCTAssertEqual(
      SecItemUpdate(query as CFDictionary, [kSecValueData: updated] as CFDictionary),
      errSecSuccess)
    XCTAssertEqual(SecItemCopyMatching(read as CFDictionary, &result), errSecSuccess)
    XCTAssertEqual(result as? Data, updated)

    XCTAssertEqual(SecItemDelete(query as CFDictionary), errSecSuccess)
    XCTAssertEqual(SecItemCopyMatching(read as CFDictionary, &result), errSecItemNotFound)
  }

}
