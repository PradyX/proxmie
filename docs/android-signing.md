# Android release signing

Configured on 2026-10-04 at the user's request. Release signing uses the
project's private RSA-2048 key with alias `proxmie`, valid for 10,000 days.
The local keystore is `/Users/prady/.proxmie/signing/proxmie-release.jks`.
The requested passwords are stored only in ignored local configuration and
GitHub Actions secrets, never in tracked files.

## Local builds

`android/key.properties` provides `storeFile` (an absolute keystore path),
`storePassword`, `keyAlias` and `keyPassword`. It is ignored by Git.
The keystore directory is owner-only and both private files have mode 600.

When explicitly requested, build with:

```sh
flutter build apk --release
```

Output: `build/app/outputs/flutter-apk/app-release.apk`.
Release builds use the release key when configured. Without `key.properties`,
release output is unsigned; the debug key is never used for release output.
Incomplete properties fail Gradle configuration with a missing-field message.
Debug signing is unchanged.

## GitHub

Repository `PradyX/proxmie` has these GitHub Actions secrets:

- `ANDROID_KEYSTORE_BASE64`: the private keystore encoded for secret storage.
- `ANDROID_KEY_ALIAS`: signing alias.
- `ANDROID_STORE_PASSWORD`: keystore password.
- `ANDROID_KEY_PASSWORD`: private-key password.

A future explicitly requested release workflow can map these secrets to
same-named environment variables and restore them before invoking Flutter:

```python
import base64
import os
from pathlib import Path

key = Path(os.environ["RUNNER_TEMP"]) / "proxmie-release.jks"
key.write_bytes(base64.b64decode(os.environ["ANDROID_KEYSTORE_BASE64"], validate=True))
key.chmod(0o600)
properties = Path("android/key.properties")
properties.write_text(
    f"storeFile={key}\n"
    f"storePassword={os.environ['ANDROID_STORE_PASSWORD']}\n"
    f"keyAlias={os.environ['ANDROID_KEY_ALIAS']}\n"
    f"keyPassword={os.environ['ANDROID_KEY_PASSWORD']}\n"
)
properties.chmod(0o600)
```

Do not echo the variables or upload signing files as build artifacts. No build
workflow or release build was added or run for this setup request.
Keep a private backup of the keystore: GitHub's secret API does not return its
plaintext value. Future updates must use the same signing identity. This new
key differs from the installed debug app's key, so it cannot update that app in
place; no app was uninstalled or replaced during this setup.

References: [Flutter Android signing](https://docs.flutter.dev/deployment/android),
[GitHub secrets](https://docs.github.com/en/actions/how-tos/write-workflows/choose-what-workflows-do/use-secrets).
