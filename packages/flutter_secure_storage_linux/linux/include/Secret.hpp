#include "FHashTable.hpp"
#include "json.hpp"
#include <gio/gio.h>
#include <libsecret/secret.h>
#include <cerrno>
#include <fcntl.h>
#include <memory>
#include <stdexcept>
#include <string>
#include <sys/file.h>
#include <sys/stat.h>
#include <unistd.h>

#define secret_autofree _GLIB_CLEANUP(secret_cleanup_free)
static inline void secret_cleanup_free(gchar **p) { secret_password_free(*p); }

// True when the process runs inside a Flatpak or Snap sandbox, where libsecret's
// Simple API (secret_password_*) can route to the portal file backend instead of
// org.freedesktop.secrets.
inline bool isSandboxedContainer(const char *flatpakInfoPath,
                                 const char *snapName) {
  if (snapName != nullptr && snapName[0] != '\0') {
    return true;
  }
  return flatpakInfoPath != nullptr &&
         g_file_test(flatpakInfoPath, G_FILE_TEST_EXISTS);
}

// Whether org.freedesktop.secrets currently has an owner on the session bus.
// A single NameHasOwner call to the bus daemon, far cheaper than
// secret_service_get_sync (no session negotiation, no collection load).
inline bool secretServiceOnSessionBus() {
  g_autoptr(GError) err = nullptr;
  g_autoptr(GDBusConnection) bus =
      g_bus_get_sync(G_BUS_TYPE_SESSION, nullptr, &err);
  if (bus == nullptr) {
    return false;
  }

  g_autoptr(GVariant) reply = g_dbus_connection_call_sync(
      bus, "org.freedesktop.DBus", "/org/freedesktop/DBus",
      "org.freedesktop.DBus", "NameHasOwner",
      g_variant_new("(s)", "org.freedesktop.secrets"), G_VARIANT_TYPE("(b)"),
      G_DBUS_CALL_FLAGS_NONE, /*timeout_msec=*/1000, nullptr, &err);
  if (reply == nullptr) {
    return false;
  }

  gboolean has_owner = FALSE;
  g_variant_get(reply, "(b)", &has_owner);
  return has_owner;
}

// True when libsecret's Simple API is NOT backed by org.freedesktop.secrets for
// this process, so warmupKeyring (which talks to the Secret Service directly)
// must be skipped.
//
// SECRET_BACKEND is libsecret's own explicit override. Otherwise only a sandbox
// can redirect the Simple API to the portal file backend, and even then only
// when the Secret Service is genuinely unreachable: a snap with the
// password-manager-service interface connected, or a flatpak granted
// --talk-name=org.freedesktop.secrets, still uses the real service, and
// warmupKeyring's missing-alias and lock guards are meaningful there.
inline bool shouldSkipKeyringWarmup(const char *flatpakInfoPath,
                                    const char *snapName,
                                    const char *secretBackendEnv,
                                    bool serviceOnBus) {
  if (secretBackendEnv != nullptr) {
    const std::string preference(secretBackendEnv);
    if (preference == "file") {
      return true;
    }
    if (preference == "service") {
      return false;
    }
  }

  return isSandboxedContainer(flatpakInfoPath, snapName) && !serviceOnBus;
}

inline bool shouldSkipKeyringWarmup() {
  // Neither the sandbox status nor the bus name changes meaningfully over the
  // process lifetime for this purpose, so decide once.
  static const bool skip = shouldSkipKeyringWarmup(
      "/.flatpak-info", g_getenv("SNAP_NAME"), g_getenv("SECRET_BACKEND"),
      secretServiceOnSessionBus());
  return skip;
}

class LibsecretError : public std::runtime_error {
  std::string error_code;

  static const char *codeFromGError(const GError *error) {
    if (error == nullptr) {
      return "Libsecret error";
    }

    if (g_error_matches(error, SECRET_ERROR, SECRET_ERROR_IS_LOCKED)) {
      return "KeyringLocked";
    }

    if (g_error_matches(error, SECRET_ERROR, SECRET_ERROR_NO_SUCH_OBJECT)) {
      return "SecretNotFound";
    }

    return "Libsecret error";
  }

  static std::string messageWithContext(const char *context,
                                        const char *message) {
    if (message == nullptr) {
      return context == nullptr ? "Libsecret error" : context;
    }

    if (context == nullptr || context[0] == '\0') {
      return message;
    }

    std::string result(context);
    result += ": ";
    result += message;
    return result;
  }

public:
  explicit LibsecretError(const char *message)
      : LibsecretError("Libsecret error", message) {}

  LibsecretError(const char *code, const char *message)
      : std::runtime_error(
            message == nullptr
                ? (code == nullptr ? "Libsecret error" : code)
                : message),
        error_code(code == nullptr ? "Libsecret error" : code) {}

  LibsecretError(const char *context, const GError *error)
      : std::runtime_error(messageWithContext(
            context, error == nullptr ? nullptr : error->message)),
        error_code(codeFromGError(error)) {}

  const char *code() const { return error_code.c_str(); }
};

// Linux stores all logical keys in one Secret Service item. A verified write
// alone cannot protect a read/modify/write from another app process: each can
// verify its own stale map before the other overwrites it. Hold the same
// advisory lock for the entire transaction, including verification/retry.
// The file contains no data; the kernel releases the lock if a process exits.
class ScopedStorageLock {
  int fd_ = -1;

public:
  static std::string pathFor(const std::string &label) {
    const char *directory = g_get_user_runtime_dir();
    struct stat info;
    if (directory == nullptr || stat(directory, &info) != 0 ||
        !S_ISDIR(info.st_mode) || info.st_uid != getuid() ||
        (info.st_mode & 0022) != 0) {
      throw LibsecretError("StorageLock",
                           "Secure storage lock directory is unavailable");
    }
    g_autofree gchar *digest = g_compute_checksum_for_string(
        G_CHECKSUM_SHA256, label.c_str(), label.size());
    return std::string(directory) + "/proxmie-secure-storage-" + digest + ".lock";
  }

  explicit ScopedStorageLock(const std::string &label) {
    const auto path = pathFor(label);
    fd_ = open(path.c_str(), O_CREAT | O_RDWR | O_CLOEXEC | O_NOFOLLOW, 0600);
    struct stat info;
    if (fd_ < 0 || fstat(fd_, &info) != 0 || !S_ISREG(info.st_mode) ||
        info.st_uid != getuid() || (info.st_mode & 0077) != 0 ||
        info.st_nlink != 1) {
      if (fd_ >= 0) {
        close(fd_);
      }
      fd_ = -1;
      throw LibsecretError("StorageLock", "Secure storage lock is unavailable");
    }
    const auto deadline = g_get_monotonic_time() + 5 * G_TIME_SPAN_SECOND;
    while (flock(fd_, LOCK_EX | LOCK_NB) != 0) {
      if ((errno != EWOULDBLOCK && errno != EAGAIN && errno != EINTR) ||
          g_get_monotonic_time() >= deadline) {
        close(fd_);
        fd_ = -1;
        throw LibsecretError("StorageLock", "Secure storage is busy; retry");
      }
      g_usleep(10000);
    }
  }

  ScopedStorageLock(const ScopedStorageLock &) = delete;
  ScopedStorageLock &operator=(const ScopedStorageLock &) = delete;

  ~ScopedStorageLock() {
    if (fd_ >= 0) {
      flock(fd_, LOCK_UN);
      close(fd_);
    }
    // Keep the inode: unlinking here would let a third process acquire a new
    // file while an existing waiter still owns or waits on the old one.
  }
};

class SecretStorage {
  FHashTable m_attributes;
  std::string label;
  SecretSchema the_schema;

  // SecretSchema only holds a pointer to the name. Capturing label.c_str() in
  // the constructor leaves that pointer dangling as soon as setLabel()
  // reassigns the string, which is how the published release ended up storing
  // every item under a garbage xdg:schema attribute. Rebuild the schema
  // whenever the label changes so the name always points at current storage.
  void rebuildSchema() {
    the_schema = {label.c_str(),
                  SECRET_SCHEMA_NONE,
                  {
                      {"account", SECRET_SCHEMA_ATTRIBUTE_STRING},
                  }};
  }

public:
  const char *getLabel() { return label.c_str(); }
  void setLabel(const char *label) {
    this->label = label;
    rebuildSchema();
  }

  SecretStorage(const char *_label = "default") : label(_label) {
    rebuildSchema();
  }

  void addAttribute(const char *key, const char *value) {
    m_attributes.insert(key, value);
  }

  // GNOME's passwordless keyring writes secret bytes with GKeyFile.set_value
  // but reads them with get_string. Escapes in nested JSON (for example \"),
  // even without raw newlines, are therefore rejected on file reload. Keep the
  // payload ASCII-safe inside Secret Service; this is encoding, not encryption.
  static std::string encodePayload(const nlohmann::json &root) {
    const auto json = root.dump();
    g_autofree gchar *encoded = g_base64_encode(
        reinterpret_cast<const guchar *>(json.data()), json.size());
    return std::string("proxmie-fss-json:v1:") + encoded;
  }

  static nlohmann::json decodePayload(const std::string &payload) {
    try {
      const std::string prefix = "proxmie-fss-json:v1:";
      std::string json = payload;
      if (payload.compare(0, prefix.size(), prefix) == 0) {
        const auto encoded = payload.substr(prefix.size());
        gsize length = 0;
        g_autofree guchar *decoded = g_base64_decode(encoded.c_str(), &length);
        if (length == 0) throw std::runtime_error("Invalid payload");
        // GLib's decoder ignores invalid bytes; require canonical Base64 so
        // corrupt or future records fail closed rather than being rewritten.
        g_autofree gchar *canonical = g_base64_encode(decoded, length);
        if (encoded != canonical) throw std::runtime_error("Invalid payload");
        json.assign(reinterpret_cast<const char *>(decoded), length);
      }
      auto root = nlohmann::json::parse(json);
      if (!root.is_object()) throw std::runtime_error("Invalid payload");
      return root;
    } catch (const std::exception &) {
      // JSON parse errors can quote their input. Never send secrets in errors.
      throw LibsecretError("StorageError",
                           "Secure storage contains invalid data; preserved");
    }
  }

  // The Secret Service replaces an item by removing the previous one and
  // creating a new one. On this backend that create is occasionally dropped
  // while still reporting success, which leaves the item empty or partial and
  // lets the next read-modify-write persist the loss. Every store is therefore
  // verified against the content we intended and retried once; the retry
  // carries the whole map, so keys removed by a dropped replace are restored.
  bool storeVerified(const nlohmann::json &root) {
    for (int attempt = 0; attempt < 2; ++attempt) {
      if (!storeToKeyring(root)) {
        return false;
      }
      try {
        if (readFromKeyring() == root) {
          return true;
        }
      } catch (const std::exception &) {
        return false;
      }
    }
    return false;
  }

  bool addItem(const char *key, const char *value) {
    const ScopedStorageLock lock(label);
    nlohmann::json root = readFromKeyring();
    root[key] = value;
    return storeVerified(root);
  }

  nlohmann::json readAllItems() {
    const ScopedStorageLock lock(label);
    return readFromKeyring();
  }

  std::string getItem(const char *key) {
    std::string result;
    nlohmann::json root = readAllItems();
    nlohmann::json value = root[key];
    if(value.is_string()){
      result = value.get<std::string>();
      return result;
    }
    return "";
  }

  bool deleteItem(const char *key) {
    const ScopedStorageLock lock(label);
    nlohmann::json root = readFromKeyring();
    if (!root.is_object() || !root.contains(key)) {
      return true;
    }
    root.erase(key);
    return storeVerified(root);
  }

  bool deleteKeyring() {
    const ScopedStorageLock lock(label);
    if (!warmupKeyring()) {
      return true;
    }
    return this->storeToKeyring(nlohmann::json::object());
  }

  bool storeToKeyring(nlohmann::json value) {
    const std::string output = encodePayload(value);
    g_autoptr(GError) err = nullptr;
    bool result = secret_password_storev_sync(
        &the_schema, m_attributes.getGHashTable(), nullptr, label.c_str(),
        output.c_str(), nullptr, &err);

    if (err) {
      throw LibsecretError("secret_password_storev_sync", err);
    }

    return result;
  }

  nlohmann::json readFromKeyring() {
    nlohmann::json value = nlohmann::json::object();
    g_autoptr(GError) err = nullptr;

    if (!warmupKeyring()) {
      return value;
    }

    secret_autofree gchar *result = secret_password_lookupv_sync(
        &the_schema, m_attributes.getGHashTable(), nullptr, &err);

    if (err) {
      throw LibsecretError("secret_password_lookupv_sync", err);
    }
    if(result != NULL && strcmp(result, "") != 0){
      value = decodePayload(result);
    }
    return value;
  }

private:
  // Ensures the default keyring is accessible and distinguishes a locked
  // collection from other storage errors. A missing default collection is
  // the normal state of a fresh profile, not a locked keyring. Do not load
  // all collections here: some Secret Service backends fail when an
  // unrelated stale item exists in another collection.
  //
  // Skipped when libsecret's Simple API is on the portal file backend (see
  // shouldSkipKeyringWarmup): that backend has no collections to alias or lock,
  // so the guards below don't apply, and secret_password_lookupv_sync /
  // storev_sync still surface a locked backing store as KeyringLocked.
  bool warmupKeyring() {
    if (shouldSkipKeyringWarmup()) {
      return true;
    }

    g_autoptr(GError) err = nullptr;

    SecretService *service = secret_service_get_sync(
        SECRET_SERVICE_OPEN_SESSION, nullptr, &err);

    if (!service) {
      throw LibsecretError("secret_service_get_sync", err);
    }

    SecretCollection *collection = secret_collection_for_alias_sync(
        service, SECRET_COLLECTION_DEFAULT, SECRET_COLLECTION_NONE, nullptr, &err);

    if (!collection) {
      const bool missingDefaultCollection = err == nullptr;
      if (missingDefaultCollection) {
        g_autoptr(GError) searchError = nullptr;
        GList *matchingItems = secret_service_search_sync(
            service, &the_schema, m_attributes.getGHashTable(),
            SECRET_SEARCH_NONE, nullptr, &searchError);
        const bool hasMatchingItems = matchingItems != nullptr;
        if (matchingItems) {
          g_list_free_full(matchingItems, g_object_unref);
        }
        g_object_unref(service);

        // With no alias and no matching item this is a fresh profile. If data
        // exists elsewhere, fail closed before a write can create a second
        // default collection and orphan the original item.
        if (searchError) {
          throw LibsecretError("secret_service_search_sync", searchError);
        }
        if (hasMatchingItems) {
          throw LibsecretError("KeyringLocked", "KeyringLocked");
        }
        return false;
      }
      g_object_unref(service);
      throw LibsecretError("secret_collection_for_alias_sync", err);
    }

    if (!secret_collection_get_locked(collection)) {
      g_object_unref(collection);
      g_object_unref(service);
      return true;
    }

    GList *to_unlock = g_list_append(nullptr, collection);
    GList *unlocked_out = nullptr;
    gint n = secret_service_unlock_sync(service, to_unlock, nullptr, &unlocked_out, nullptr);
    g_list_free(to_unlock);
    if (unlocked_out) {
      g_list_free_full(unlocked_out, g_object_unref);
    }
    g_object_unref(collection);
    g_object_unref(service);

    if (n == 0) {
      throw LibsecretError("KeyringLocked", "KeyringLocked");
    }

    return true;
  }
};
