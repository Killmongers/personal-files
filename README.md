# Personal Files

A standalone, strictly offline, privacy-first Android file manager (`com.swastik.files`) built with **Kotlin** and **Material 3 Views**, styled after Google Files with hardware-backed AES-256-GCM encrypted Safe Folder storage.

> **Offline guarantee:** Zero `INTERNET` or network permissions are declared in `AndroidManifest.xml`. Your files, search queries, thumbnails, and encryption keys never leave the device.

## Security & Privacy Architecture

- **Zero Network Footprint**: No `INTERNET` permission, no cloud sync, no telemetry, and `allowBackup="false"` so private app storage is excluded from Android backups.
- **Encrypted Safe Folder (Vault)**:
  - Uses envelope encryption: a hardware-backed **Android Keystore** Key-Encryption Key (`AES/GCM/NoPadding`, 256-bit) seals a random 256-bit Data-Encryption Key (DEK).
  - Vault files inside `filesDir/vault/` are encrypted via **streaming 64 KB AES-256-GCM chunks** (`FileSecurityPolicy`) with per-chunk nonce derivation and AAD index/EOF authentication — keeping memory usage constant even for large videos.
- **Biometrics & PBKDF2 PIN Lock**:
  - Supports fingerprint / device biometric authentication (`androidx.biometric:biometric:1.1.0`) and a salted **PBKDF2** (`100,000` iterations) PIN verified in constant time (`MessageDigest.isEqual`) with exponential lockout backoff after 5 failed attempts.
  - Optional full-app lock on launch and automatic vault re-locking when leaving the foreground.
- **Leak & Path-Traversal Defenses**:
  - `FLAG_SECURE` enabled by default to block screenshots and hide previews in Android Recents.
  - Safe sharing via `FileProvider` restricted exclusively to external storage (`xml/file_paths.xml` never exposes `filesDir/vault/` or `trash/`).
  - Canonical path validation (`resolveSafeChildPath`) blocks Zip-Slip and `../` traversal during archive extraction or renames.
  - Decrypted temporary vault previews exist only inside private cache during active viewing and are deleted immediately on exit.

## Features

- **Browse (`BrowseFragment`)**: Storage usage breakdown (`StatFs`), category counts (`Downloads`, `Images`, `Videos`, `Audio`, `Documents`, `Archives`, `Apps (APKs)`), and quick access to `Safe Folder` & `Trash`.
- **Files (`FilesFragment`)**: Breadcrumb directory explorer, sort by Name / Date / Size, List/Grid layout toggle, New Folder, Rename, Copy/Move paste bar, Compress to `.zip`, safe `.zip` extraction, Share, Move to Safe Folder, and Move to Trash.
- **Safe (`SafeFragment`)**: Biometric/PIN gated encrypted Safe Folder + in-app Trash bin with Restore and Permanent Delete.
- **Search**: Live offline search across device storage with dimmed backdrop overlay and single-press Back dismissal (`SearchEditText`).
- **Offline Previewer (`FilePreviewActivity`)**: Built-in sampled image viewer, monospace text/code viewer, and `.zip` contents inspector.

## Project Structure

```text
app/src/
├── main/
│   ├── AndroidManifest.xml
│   ├── java/com/swastik/files/
│   │   ├── PersonalFilesApp.kt
│   │   ├── core/      # Pure JVM file models, formatting, sort/filter, Zip-Slip & crypto primitives
│   │   ├── data/      # Storage browsing, MediaStore category queries, safe ZIP operations
│   │   ├── security/  # Keystore envelope cipher, SecurityPreferences, VaultRepository, TrashRepository
│   │   └── ui/        # MainActivity, ViewPager2 fragments, adapters, previewer & security settings
│   └── res/           # Material 3 DayNight themes, layouts, FileProvider paths, vector icons
└── test/java/com/swastik/files/core/
    ├── FileBrowserLogicTest.kt
    ├── FileFormatterTest.kt
    └── FileSecurityPolicyTest.kt
```

## Build, Test & Install

1. Run unit tests:
   ```bash
   ./gradlew testDebugUnitTest
   ```
2. Build APKs:
   ```bash
   ./gradlew assembleDebug
   ./gradlew assembleRelease
   ```
3. Install on connected device:
   ```bash
   adb install -r app/build/outputs/apk/release/app-release.apk
   ```
