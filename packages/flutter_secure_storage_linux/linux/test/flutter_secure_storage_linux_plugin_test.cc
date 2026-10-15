#include <gtest/gtest.h>
#include <spawn.h>
#include <sys/wait.h>
#include <unistd.h>

#include <cstdlib>
#include <memory>
#include <string>
#include <vector>

#include "include/Secret.hpp"

extern char **environ;

namespace flutter_secure_storage_linux {
namespace test {

TEST(StoragePayloadTest, NestedJsonSurvivesGnomeTextKeyringReload) {
  const nlohmann::json original = {
      {"catalog", R"({"schemaVersion":2,"profile":{"name":"Synthetic lab"}})"},
      {"credential", "synthetic\\secret\nwith a newline"},
      {"unicode", "日本語"}};
  // Match GNOME's textual secret writer/reader, including a disk-format parse.
  g_autoptr(GKeyFile) before = g_key_file_new();
  const auto encoded = SecretStorage::encodePayload(original);
  g_key_file_set_value(before, "synthetic-item", "secret", encoded.c_str());
  gsize size = 0;
  g_autofree gchar *disk = g_key_file_to_data(before, &size, nullptr);
  g_autoptr(GKeyFile) after = g_key_file_new();
  g_autoptr(GError) error = nullptr;
  ASSERT_TRUE(
      g_key_file_load_from_data(after, disk, size, G_KEY_FILE_NONE, &error));
  ASSERT_EQ(error, nullptr);
  g_autofree gchar *reloaded =
      g_key_file_get_string(after, "synthetic-item", "secret", &error);
  ASSERT_EQ(error, nullptr);
  ASSERT_NE(reloaded, nullptr);
  EXPECT_EQ(SecretStorage::decodePayload(reloaded), original);
}

TEST(StoragePayloadTest, ExistingJsonRecordsRemainReadable) {
  const nlohmann::json original = {{"catalog", R"({"schemaVersion":2})"},
                                   {"credential", "synthetic"}};
  EXPECT_EQ(SecretStorage::decodePayload(original.dump()), original);
}

TEST(StoragePayloadTest, CorruptAndUnknownFormatsFailWithoutQuotingSecrets) {
  for (const auto *value :
       {"proxmie-fss-json:v1:!!!",
        "proxmie-fss-json:v2:e30=", "proxmie-fss-json:v1:e30=\n", "[]",
        "{synthetic-secret-that-must-not-be-reported"}) {
    try {
      SecretStorage::decodePayload(value);
      FAIL() << "invalid payload accepted";
    } catch (const LibsecretError &error) {
      EXPECT_STREQ(error.what(),
                   "Secure storage contains invalid data; preserved");
    }
  }
}

class SecretStorageTest : public ::testing::Test {
protected:
  void SetUp() override {
    g_autofree gchar *id = g_uuid_string_random();
    label_ = std::string("proxmie.native-storage-test.") + id;
    account_ = label_ + ".account";
    RecordProperty("storage_namespace", label_);
    storage_ = std::make_unique<SecretStorage>(label_.c_str());
    storage_->addAttribute("account", account_.c_str());
    ASSERT_TRUE(storage_->readAllItems().empty());
  }

  void TearDown() override {
    // Remove only this test's unique item, rather than leaving an empty item.
    const SecretSchema schema = {label_.c_str(),
                                 SECRET_SCHEMA_NONE,
                                 {{"account", SECRET_SCHEMA_ATTRIBUTE_STRING}}};
    g_autoptr(GError) error = nullptr;
    g_autoptr(SecretService) service =
        secret_service_get_sync(SECRET_SERVICE_OPEN_SESSION, nullptr, &error);
    ASSERT_EQ(error, nullptr);
    ASSERT_NE(service, nullptr);
    g_autoptr(GHashTable) attributes =
        g_hash_table_new(g_str_hash, g_str_equal);
    g_hash_table_insert(attributes, (gpointer) "account",
                        (gpointer)account_.c_str());
    GList *items = secret_service_search_sync(
        service, &schema, attributes, SECRET_SEARCH_NONE, nullptr, &error);
    ASSERT_EQ(error, nullptr);
    for (GList *it = items; it; it = it->next) {
      g_autoptr(GHashTable) found =
          secret_item_get_attributes(SECRET_ITEM(it->data));
      const auto *account =
          static_cast<const char *>(g_hash_table_lookup(found, "account"));
      const auto *schemaName =
          static_cast<const char *>(g_hash_table_lookup(found, "xdg:schema"));
      EXPECT_STREQ(account, account_.c_str());
      EXPECT_STREQ(schemaName, label_.c_str());
      if (g_strcmp0(account, account_.c_str()) != 0 ||
          g_strcmp0(schemaName, label_.c_str()) != 0)
        continue;
      EXPECT_TRUE(
          secret_item_delete_sync(SECRET_ITEM(it->data), nullptr, &error));
      EXPECT_EQ(error, nullptr);
    }
    g_list_free_full(items, g_object_unref);
    items = secret_service_search_sync(service, &schema, attributes,
                                       SECRET_SEARCH_NONE, nullptr, &error);
    EXPECT_EQ(error, nullptr);
    EXPECT_EQ(items, nullptr);
    g_list_free_full(items, g_object_unref);
    EXPECT_TRUE(storage_->readAllItems().empty());
    const auto path = ScopedStorageLock::pathFor(label_);
    if (access(path.c_str(), F_OK) == 0) {
      EXPECT_EQ(unlink(path.c_str()), 0);
    }
  }

  std::unique_ptr<SecretStorage> storage_;
  std::string label_, account_;
};

// Exec independent processes rather than reusing libsecret's D-Bus connection
// after fork. The child accepts only the test fixture's unique namespace.
TEST(ConcurrentStorageChild, WritesIsolatedRecords) {
  const char *label = g_getenv("FSS_STORAGE_TEST_LABEL");
  const char *writer = g_getenv("FSS_STORAGE_TEST_WRITER");
  if (label == nullptr || writer == nullptr)
    GTEST_SKIP();
  const std::string prefix = "proxmie.native-storage-test.";
  ASSERT_EQ(std::string(label).rfind(prefix, 0), 0u);
  ASSERT_TRUE(g_uuid_string_is_valid(label + prefix.size()));
  ASSERT_TRUE(std::string(writer) == "credentials" ||
              std::string(writer) == "notifications");
  SecretStorage storage(label);
  const auto account = std::string(label) + ".account";
  storage.addAttribute("account", account.c_str());
  for (int i = 0; i < 40; ++i) {
    const auto key = std::string(writer) + "-" + std::to_string(i);
    ASSERT_TRUE(storage.addItem(key.c_str(), "synthetic-value"));
  }
}

static pid_t spawnStorageWriter(const std::string &label, const char *writer) {
  std::vector<std::string> environment;
  for (char **entry = environ; *entry; ++entry) {
    const std::string value(*entry);
    if (value.rfind("FSS_STORAGE_TEST_", 0) != 0)
      environment.push_back(value);
  }
  environment.push_back("FSS_STORAGE_TEST_LABEL=" + label);
  environment.push_back(std::string("FSS_STORAGE_TEST_WRITER=") + writer);
  std::vector<char *> env;
  for (auto &value : environment)
    env.push_back(value.data());
  env.push_back(nullptr);
  char program[] = "/proc/self/exe";
  char filter[] = "--gtest_filter=ConcurrentStorageChild.WritesIsolatedRecords";
  char *args[] = {program, filter, nullptr};
  pid_t pid = -1;
  return posix_spawn(&pid, program, nullptr, nullptr, args, env.data()) == 0
             ? pid
             : -1;
}

TEST_F(SecretStorageTest, ConcurrentProcessesPreserveEveryRecord) {
  ASSERT_TRUE(storage_->addItem("saved-catalog", "synthetic-catalog"));
  ASSERT_TRUE(storage_->addItem("saved-credential", "synthetic-credential"));
  const auto first = spawnStorageWriter(label_, "credentials");
  const auto second = spawnStorageWriter(label_, "notifications");
  // Reap both even if a child fails, before the fixture removes its records.
  for (const auto pid : {first, second}) {
    EXPECT_GT(pid, 0);
    if (pid > 0) {
      int status = 0;
      EXPECT_EQ(waitpid(pid, &status, 0), pid);
      EXPECT_TRUE(WIFEXITED(status) && WEXITSTATUS(status) == 0);
    }
  }
  const auto data = storage_->readAllItems();
  EXPECT_EQ(data.value("saved-catalog", ""), "synthetic-catalog");
  EXPECT_EQ(data.value("saved-credential", ""), "synthetic-credential");
  for (const auto *group : {"credentials", "notifications"}) {
    for (int i = 0; i < 40; ++i) {
      EXPECT_TRUE(data.contains(std::string(group) + "-" + std::to_string(i)));
    }
  }
  EXPECT_EQ(data.size(), 82u);
}

class ScopedStorageLockTest : public ::testing::Test {
protected:
  std::string label_, path_;

  void SetUp() override {
    g_autofree gchar *id = g_uuid_string_random();
    label_ = std::string("proxmie.native-lock-test.") + id;
    path_ = ScopedStorageLock::pathFor(label_);
    RecordProperty("storage_lock_path", path_);
  }

  void TearDown() override {
    struct stat info;
    if (lstat(path_.c_str(), &info) == 0) {
      ASSERT_EQ(info.st_uid, getuid());
      EXPECT_EQ(unlink(path_.c_str()), 0);
    }
  }

  // Only async-signal-safe system calls run between fork and _exit; no GLib
  // connection or allocator is used in a fork of the test process.
  int tryFromChild() {
    const char *path = path_.c_str();
    const auto pid = fork();
    if (pid == 0) {
      const int fd = open(path, O_RDWR | O_CLOEXEC | O_NOFOLLOW);
      if (fd < 0)
        _exit(2);
      const int result = flock(fd, LOCK_EX | LOCK_NB);
      const bool busy = errno == EWOULDBLOCK || errno == EAGAIN;
      close(fd);
      _exit(result == 0 ? 0 : busy ? 1 : 2);
    }
    if (pid < 0)
      return 2;
    int status = 0;
    if (waitpid(pid, &status, 0) != pid || !WIFEXITED(status))
      return 2;
    return WEXITSTATUS(status);
  }
};

TEST_F(ScopedStorageLockTest, OtherProcessWaitsUntilTransactionReleasesLock) {
  {
    const ScopedStorageLock lock(label_);
    EXPECT_EQ(tryFromChild(), 1);
    struct stat info;
    ASSERT_EQ(stat(path_.c_str(), &info), 0);
    EXPECT_EQ(info.st_uid, getuid());
    EXPECT_EQ(info.st_mode & 0777, 0600);
  }
  EXPECT_EQ(tryFromChild(), 0);
}

TEST_F(ScopedStorageLockTest, RejectsSymlinkWithoutFollowingIt) {
  ASSERT_EQ(symlink("/dev/null", path_.c_str()), 0);
  EXPECT_THROW(ScopedStorageLock lock(label_), LibsecretError);
}

TEST_F(ScopedStorageLockTest, ProcessExitReleasesLock) {
  int ready[2];
  ASSERT_EQ(pipe(ready), 0);
  const char *path = path_.c_str();
  const auto pid = fork();
  if (pid == 0) {
    close(ready[0]);
    const int fd = open(path, O_CREAT | O_RDWR | O_CLOEXEC | O_NOFOLLOW, 0600);
    if (fd < 0 || flock(fd, LOCK_EX | LOCK_NB) != 0)
      _exit(2);
    const char marker = 'L';
    if (write(ready[1], &marker, 1) != 1)
      _exit(2);
    alarm(5);
    for (;;)
      pause();
  }
  close(ready[1]);
  if (pid < 0) {
    close(ready[0]);
    FAIL() << "fork failed";
  }
  char marker = 0;
  const auto count = read(ready[0], &marker, 1);
  close(ready[0]);
  EXPECT_EQ(count, 1);
  EXPECT_EQ(marker, 'L');
  if (count == 1) {
    EXPECT_EQ(tryFromChild(), 1);
    EXPECT_EQ(kill(pid, SIGKILL), 0);
  }
  int status = 0;
  EXPECT_EQ(waitpid(pid, &status, 0), pid);
  const ScopedStorageLock lock(label_);
}

TEST_F(ScopedStorageLockTest, RejectsSharedPermissions) {
  const int fd = open(path_.c_str(), O_CREAT | O_EXCL | O_RDWR, 0600);
  ASSERT_GE(fd, 0);
  ASSERT_EQ(fchmod(fd, 0644), 0);
  close(fd);
  EXPECT_THROW(ScopedStorageLock lock(label_), LibsecretError);
}

// Validates that a string contains only valid UTF-8 sequences.
static bool isValidUtf8(const std::string &s) {
  const unsigned char *bytes =
      reinterpret_cast<const unsigned char *>(s.data());
  size_t i = 0;
  while (i < s.size()) {
    unsigned char c = bytes[i];
    int trailing = 0;
    if (c <= 0x7F) {
      ++i;
      continue;
    } else if ((c & 0xE0) == 0xC0) {
      trailing = 1;
    } else if ((c & 0xF0) == 0xE0) {
      trailing = 2;
    } else if ((c & 0xF8) == 0xF0) {
      trailing = 3;
    } else {
      return false;
    }
    ++i;
    for (int t = 0; t < trailing; ++t, ++i) {
      if (i >= s.size() || (bytes[i] & 0xC0) != 0x80)
        return false;
    }
  }
  return true;
}

TEST_F(SecretStorageTest, WriteAndReadRoundTrip) {
  ASSERT_TRUE(storage_->addItem("key1", "value1"));
  EXPECT_EQ(storage_->getItem("key1"), "value1");
}

TEST_F(SecretStorageTest,
       LegacyPayloadMigratesOnlyOnWriteAndKeepsExistingKeys) {
  const SecretSchema schema = {label_.c_str(),
                               SECRET_SCHEMA_NONE,
                               {{"account", SECRET_SCHEMA_ATTRIBUTE_STRING}}};
  g_autoptr(GHashTable) attributes = g_hash_table_new(g_str_hash, g_str_equal);
  g_hash_table_insert(attributes, (gpointer) "account",
                      (gpointer)account_.c_str());
  const std::string legacy = R"({"existing":"synthetic-preserved"})";
  g_autoptr(GError) error = nullptr;
  ASSERT_TRUE(secret_password_storev_sync(&schema, attributes, nullptr,
                                          label_.c_str(), legacy.c_str(),
                                          nullptr, &error));
  ASSERT_EQ(error, nullptr);
  EXPECT_EQ(storage_->getItem("existing"), "synthetic-preserved");
  secret_autofree gchar *before =
      secret_password_lookupv_sync(&schema, attributes, nullptr, &error);
  ASSERT_EQ(error, nullptr);
  ASSERT_NE(before, nullptr);
  EXPECT_EQ(std::string(before), legacy);
  ASSERT_TRUE(storage_->addItem("new", R"({"nested":"synthetic"})"));
  secret_autofree gchar *after =
      secret_password_lookupv_sync(&schema, attributes, nullptr, &error);
  ASSERT_EQ(error, nullptr);
  ASSERT_NE(after, nullptr);
  EXPECT_EQ(std::string(after).rfind("proxmie-fss-json:v1:", 0), 0u);
  EXPECT_EQ(storage_->getItem("existing"), "synthetic-preserved");
  EXPECT_EQ(storage_->getItem("new"), R"({"nested":"synthetic"})");
}

TEST_F(SecretStorageTest, ReadMissingKeyReturnsEmpty) {
  EXPECT_EQ(storage_->getItem("nonexistent"), "");
}

TEST_F(SecretStorageTest, OverwriteReturnsNewValue) {
  storage_->addItem("k", "first");
  storage_->addItem("k", "second");
  EXPECT_EQ(storage_->getItem("k"), "second");
}

TEST_F(SecretStorageTest, ContainsKeyTrueAfterWrite) {
  storage_->addItem("k", "v");
  nlohmann::json data = storage_->readAllItems();
  EXPECT_TRUE(data.contains("k"));
}

TEST_F(SecretStorageTest, ContainsKeyFalseForMissing) {
  nlohmann::json data = storage_->readAllItems();
  EXPECT_FALSE(data.contains("nonexistent"));
}

TEST_F(SecretStorageTest, DeleteRemovesKey) {
  storage_->addItem("k", "v");
  storage_->deleteItem("k");
  EXPECT_EQ(storage_->getItem("k"), "");
  nlohmann::json data = storage_->readAllItems();
  EXPECT_FALSE(data.contains("k"));
}

TEST_F(SecretStorageTest, DeleteNonexistentIsNoOp) {
  EXPECT_NO_THROW(storage_->deleteItem("never_written"));
}

TEST_F(SecretStorageTest, DeleteAllClearsStorage) {
  storage_->addItem("a", "1");
  storage_->addItem("b", "2");
  storage_->deleteKeyring();
  EXPECT_EQ(storage_->getItem("a"), "");
  EXPECT_EQ(storage_->getItem("b"), "");
}

TEST_F(SecretStorageTest, ReadAllReturnsAllEntries) {
  storage_->addItem("k1", "v1");
  storage_->addItem("k2", "v2");
  nlohmann::json data = storage_->readAllItems();
  EXPECT_EQ(data["k1"], "v1");
  EXPECT_EQ(data["k2"], "v2");
}

// deleteKeyring() must persist "{}" not "null". Storing "null" causes
// readFromKeyring() to return a null JSON value, which is undefined to
// iterate and inconsistent across nlohmann versions.
TEST_F(SecretStorageTest, DeleteKeyringStoresEmptyObjectNotNull) {
  storage_->addItem("k", "v");
  storage_->deleteKeyring();

  nlohmann::json data = storage_->readAllItems();
  EXPECT_FALSE(data.is_null()) << "got: " << data.dump();
  EXPECT_TRUE(data.is_object());
  EXPECT_EQ(data.size(), 0u);
}

TEST_F(SecretStorageTest, IteratingItemsAfterDeleteKeyringIsEmptyAndSafe) {
  storage_->addItem("k", "v");
  storage_->deleteKeyring();

  nlohmann::json data = storage_->readAllItems();
  int count = 0;
  ASSERT_NO_THROW({
    for (const auto &item : data.items()) {
      (void)item;
      ++count;
    }
  });
  EXPECT_EQ(count, 0);
}

TEST_F(SecretStorageTest, WriteAndReadAfterDeleteKeyringIsCorrect) {
  storage_->addItem("before", "old");
  storage_->deleteKeyring();

  ASSERT_TRUE(storage_->addItem("after", "new"));
  EXPECT_EQ(storage_->getItem("after"), "new");
  EXPECT_EQ(storage_->getItem("before"), "");

  nlohmann::json data = storage_->readAllItems();
  EXPECT_TRUE(data.is_object());
  EXPECT_EQ(data.size(), 1u) << "got: " << data.dump();
}

TEST_F(SecretStorageTest, StoredValuesAreValidUtf8) {
  const std::string key = "utf8_key";
  const std::string value = "valid-utf8-\xC3\xA9-value";
  storage_->addItem(key.c_str(), value.c_str());

  const std::string result = storage_->getItem(key.c_str());
  EXPECT_EQ(result, value);
  EXPECT_TRUE(isValidUtf8(result));
  EXPECT_TRUE(isValidUtf8(key));
}

// Provides a path that exists (stand-in for /.flatpak-info) and one that does
// not, without depending on platform-specific files.
class ShouldSkipKeyringWarmupTest : public ::testing::Test {
protected:
  void SetUp() override {
    char tmpl[] = "/tmp/fss_flatpak_info_XXXXXX";
    int fd = mkstemp(tmpl);
    ASSERT_NE(fd, -1);
    close(fd);
    existing_path_ = tmpl;
  }

  void TearDown() override { unlink(existing_path_.c_str()); }

  std::string existing_path_;
  static constexpr const char *kMissingPath = "/nonexistent/.flatpak-info";
};

TEST_F(ShouldSkipKeyringWarmupTest, NotSandboxedRunsWarmup) {
  EXPECT_FALSE(shouldSkipKeyringWarmup(kMissingPath, nullptr, nullptr, false));
  EXPECT_FALSE(shouldSkipKeyringWarmup(kMissingPath, nullptr, nullptr, true));
}

TEST_F(ShouldSkipKeyringWarmupTest, SandboxedWithoutServiceSkips) {
  EXPECT_TRUE(
      shouldSkipKeyringWarmup(existing_path_.c_str(), nullptr, nullptr, false));
  EXPECT_TRUE(shouldSkipKeyringWarmup(kMissingPath, "my-snap", nullptr, false));
}

TEST_F(ShouldSkipKeyringWarmupTest, SandboxedWithServiceRunsWarmup) {
  EXPECT_FALSE(
      shouldSkipKeyringWarmup(existing_path_.c_str(), nullptr, nullptr, true));
  EXPECT_FALSE(shouldSkipKeyringWarmup(kMissingPath, "my-snap", nullptr, true));
}

TEST_F(ShouldSkipKeyringWarmupTest, EmptySnapNameIsNotSandboxed) {
  EXPECT_FALSE(shouldSkipKeyringWarmup(kMissingPath, "", nullptr, false));
}

TEST_F(ShouldSkipKeyringWarmupTest, SecretBackendFileForcesSkip) {
  EXPECT_TRUE(shouldSkipKeyringWarmup(kMissingPath, nullptr, "file", true));
}

TEST_F(ShouldSkipKeyringWarmupTest, SecretBackendServiceForcesWarmup) {
  EXPECT_FALSE(shouldSkipKeyringWarmup(existing_path_.c_str(), "my-snap",
                                       "service", false));
}

TEST_F(ShouldSkipKeyringWarmupTest,
       UnrecognizedSecretBackendFallsBackToDetection) {
  EXPECT_TRUE(shouldSkipKeyringWarmup(existing_path_.c_str(), nullptr,
                                      "something-else", false));
  EXPECT_FALSE(
      shouldSkipKeyringWarmup(kMissingPath, nullptr, "something-else", false));
}

// Exercises the real D-Bus call against whatever session bus this process is
// connected to. Skipped unless CI points FSS_EXPECT_SECRET_SERVICE_REACHABLE
// at a specific bus policy (see the "Verify Secret Service Reachability"
// steps in ci.yml), since the answer otherwise depends on the environment.
TEST(SecretServiceOnSessionBusTest, MatchesConfiguredBusPolicy) {
  const char *expected = g_getenv("FSS_EXPECT_SECRET_SERVICE_REACHABLE");
  if (expected == nullptr) {
    GTEST_SKIP() << "set FSS_EXPECT_SECRET_SERVICE_REACHABLE=0|1 to run this "
                    "against a specific D-Bus policy";
  }
  const bool want = std::string(expected) == "1";
  EXPECT_EQ(secretServiceOnSessionBus(), want);
}

} // namespace test
} // namespace flutter_secure_storage_linux
