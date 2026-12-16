# Mo3ta-Recover

[![Android CI/CD](https://github.com/MahmoudMabrok/Recover/actions/workflows/android-ci.yml/badge.svg)](https://github.com/MahmoudMabrok/Recover/actions/workflows/android-ci.yml)

Android data-recovery app (Kotlin + Jetpack Compose) that finds and copies back
photos, videos, audio and documents that are still recoverable on a stock,
non-rooted device: Android trash items (API 30+), files missing from the media
index, hidden leftovers, and files inside folders you pick.

- **Package:** `top.mo3ta.recover`
- **minSdk:** 26 (Android 8.0) · **targetSdk:** 36
- **Version:** 1.2.0
- **100% on-device.** No accounts, no uploads, no analytics. See [PRIVACY.md](PRIVACY.md).

## Honest limitations

Modern Android (file-based encryption, scoped storage, TRIM) usually destroys
truly deleted files quickly, so permanently deleted data generally **cannot**
be reconstructed without root. Mo3ta-Recover recovers what is still there:

- items in the system trash / Recently Deleted,
- files present on disk but not indexed by `MediaStore` (orphaned/unindexed),
- leftover copies in selected folders (DCIM, Download, chats, caches…, when you grant that folder).

Recovery always **copies** into `<chosen folder>/Mo3ta-Recover/`. Originals are never moved or deleted, and existing recovered files are never overwritten.

> On Android 13+ non-media files in Download (PDFs, ZIPs…) are not exposed to
> apps through `MediaStore`. Add that folder with the **Download quick-pick**
> (or Settings → Folders to scan) so SAF scanning can see them.

## Features

### Scanning

- Progressive permission onboarding per Android version
  - API 33+: `READ_MEDIA_IMAGES/VIDEO/AUDIO` (+ selected-photos on API 34+)
  - API 29–32: `READ_EXTERNAL_STORAGE`
  - API 26–28: legacy read/write storage permissions
  - Any version: pick specific folders via SAF (Storage Access Framework)
- Scan of MediaStore (images/videos/audio/documents), deduplicated against SAF folder scans
- Optional SHA-256 hashing, optional hidden-file scanning
- **Deep integrity analysis:** magic-byte sniffing, type-mismatch detection (renamed files),
  truncated/corrupt flagging via end-marker search (JPEG/PNG/PDF/ZIP) and MP4 box walking;
  WebP/WAV/SQLite lengths are read from their headers. Recovery trims trailing garbage.
- **Incremental rescan**: completed scans prune stale rows instead of wiping the index
- **Quick-pick folders**: DCIM / Pictures / Download / Movies shortcuts that open the system
  picker at the right place (enable hidden files to also catch `.thumbnails` leftovers)
- “Media may still be indexing” hint plus an inline **Scan again** when a scan finds 0 files

### Results & preview

- Search, type/status filters, a **Duplicates** filter, and sort by date, size or name
- EXIF viewer (camera, taken date, aperture/exposure/ISO, dimensions, GPS) for photos
- Share or open a file in another app; thumbnails for images (including carved ones)

### Recovery

- Multi-select recovery with progress, cancellation and collision-safe names
- **Post-recovery SHA-256 verification** when hashing is enabled
- History log, plus **Open recovery folder** from Results and Settings

### Disk-image carving (non-root)

- Pick a `.img`/`.dd`/raw file and carve **JPEG, PNG, PDF, ZIP, MP4, WebP, WAV and SQLite**
  out of it by signature; MP4 lengths refined by box-walking
- Carved files appear in Results under the **Carved** filter, can be previewed from cache,
  and recover as normal files with exact segment extraction

### UIKit / platform

- Material 3 + Compose, dynamic light/dark theme, RTL-ready (`supportsRtl`)
- Room persistence, Coil image loading, Navigation Compose, manual DI

## Build

Requirements: JDK 17, Android SDK platform 36.

```bash
export JAVA_HOME=/opt/jdk17
export ANDROID_HOME=$HOME/Android/Sdk
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew connectedDebugAndroidTest   # needs a device/emulator
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

### Release signing

Release signing is opt-in. Create `keystore.properties` in the repo root:

```properties
storeFile=/absolute/path/to/release.keystore
storePassword=…
keyAlias=…
keyPassword=…
```

(Or set `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
`RELEASE_KEY_PASSWORD`.) Without it, `assembleRelease`/`bundleRelease` still
produce **unsigned** artifacts.

## Project layout

```
app/src/main/java/top/mo3ta/recover/
├── MainActivity.kt          # NavHost + SAF/permission launchers
├── Mo3taRecoverApp.kt       # manual DI container
├── data/
│   ├── model/               # ScannedFile, RecoveryRecord, enums
│   ├── classify/            # pure, unit-tested classification helpers
│   ├── analyze/             # magic-byte + header/end-marker integrity analysis
│   ├── carve/               # streaming signature carver
│   ├── db/                  # Room entities/DAOs/database
│   ├── permission/          # per-API permission sets
│   ├── scan/                # MediaStoreScanner, SafScanner, FileScanner
│   ├── recovery/            # RecoveryEngine (SAF copy) + carved preview cache
│   └── settings/            # SharedPreferences store
└── ui/
    ├── RecoveryViewModel.kt
    ├── theme/
    └── screens/             # Home, Scan, Results, Preview, History, Settings, Carve
```

## Tests

- JVM unit tests: classifier, integrity analyzer (incl. WebP/WAV/SQLite header lengths),
  signature carver (JPEG/PNG/PDF/ZIP/MP4/WebP/WAV/SQLite)
- Instrumented tests (`app/src/androidTest`): Room insert/prune behaviour and on-device carving

## CI/CD

GitHub Actions (`.github/workflows/android-ci.yml`):

- **CI** on every push/PR to `main`: unit tests → lint → debug + release APK + release AAB
- **Instrumented** job: emulator (API 34) runs `connectedDebugAndroidTest` on pushes/tags
  (advisory; skipped on PRs)
- **CD**: pushing a `v*` tag publishes a GitHub Release with the APK/AAB
- **Signed builds**: if `RELEASE_KEYSTORE_BASE64` and the `RELEASE_*` secrets are set,
  the release artifacts are signed; otherwise they are unsigned so forks still build

## Roadmap

1. **Phase 2 — smarter non-root recovery — ✅ implemented:** magic-byte MIME sniffing,
   truncated/corrupt detection, type-mismatch detection, trailing-data trimming, incremental
   rescan, quick-pick folders, duplicates, sorting, post-recovery verification.
2. **Phase 3 — Expert (root) mode — ⛔ not applicable non-root:** raw block-device access is
   blocked by Android on stock devices. The non-root equivalent is Phase 4.
3. **Phase 4 — disk-image carving — ✅ implemented (non-root):** JPEG/PNG/PDF/ZIP/MP4/WebP/
   WAV/SQLite by signature, with exact-segment recovery and cached previews.
4. **Next:** Arabic localization (RTL), background scanning via WorkManager/foreground service,
   GIF/HEIC carving, NDK/PC companion for very large images, Play Store listing + Data Safety.
