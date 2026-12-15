# Mo3ta-Recover

[![Android CI/CD](https://github.com/MahmoudMabrok/Recover/actions/workflows/android-ci.yml/badge.svg)](https://github.com/MahmoudMabrok/Recover/actions/workflows/android-ci.yml)

Android data-recovery app (Kotlin + Jetpack Compose) that finds and copies back
photos, videos, audio and documents that are still recoverable on a stock,
non-rooted device: Android trash items (API 30+), files missing from the media
index, hidden leftovers, and files inside folders you pick.

- **Package:** `top.mo3ta.recover`
- **minSdk:** 26 (Android 8.0) · **targetSdk:** 36
- **100% on-device.** No accounts, no uploads, no analytics.

## Honest limitations

Modern Android (file-based encryption, scoped storage, TRIM) usually destroys
truly deleted files quickly, so permanently deleted data generally **cannot**
be reconstructed without root. Mo3ta-Recover recovers what is still there:

- items in the system trash / Recently Deleted,
- files present on disk but not indexed by `MediaStore` (orphaned/unindexed),
- leftover copies in selected folders (DCIM, Download, chats, caches…, when you grant that folder).

Recovery always **copies** into `<chosen folder>/Mo3ta-Recover/`. Originals are never moved or deleted, and existing recovered files are never overwritten.

## Features (MVP)

- Progressive permission onboarding per Android version
  - API 33+: `READ_MEDIA_IMAGES/VIDEO/AUDIO` (+ selected-photos on API 34+)
  - API 29–32: `READ_EXTERNAL_STORAGE`
  - API 26–28: legacy read/write storage permissions
  - Any version: pick specific folders via SAF (Storage Access Framework)
- Scan of MediaStore (images/videos/audio/documents), deduplicated against SAF folder scans
- Optional SHA-256 hashing, optional hidden-file scanning
- **Deep integrity analysis** (Phase 2): magic-byte sniffing, type-mismatch detection (renamed files),
  truncated/corrupt flagging via end-marker search (JPEG/PNG/PDF/ZIP) and MP4 box walking;
  recovery trims trailing garbage to the real end of file
- **Incremental rescan**: completed scans prune stale rows instead of wiping the index
- **Quick-pick folders**: DCIM / Pictures / Download / Movies shortcuts that open the system
  picker at the right place (enable hidden files to also catch `.thumbnails` leftovers)
- **Disk-image carving** (Phase 4, non-root): pick a `.img`/`.dd` file and carve JPEG/PNG/MP4/PDF/ZIP
  out of it by signature; MP4 lengths refined by box-walking; carved files recover as normal files
- Results with search, filters (type / trash / not-indexed), grid preview, multi-select
- File preview (photos, videos, documents via external app)
- Recovery with progress, cancellation, collision-safe names, and a full history log
- Settings: scan folders, recovery destination, scan toggles, clear scan index

## Build

Requirements: JDK 17, Android SDK platform 36.

```bash
export JAVA_HOME=/opt/jdk17
export ANDROID_HOME=$HOME/Android/Sdk
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

APK: `app/build/outputs/apk/debug/app-debug.apk`

## Project layout

```
app/src/main/java/top/mo3ta/recover/
├── MainActivity.kt          # NavHost + SAF/permission launchers
├── Mo3taRecoverApp.kt       # manual DI container
├── data/
│   ├── model/               # ScannedFile, RecoveryRecord, enums
│   ├── classify/            # pure, unit-tested classification helpers
│   ├── db/                  # Room entities/DAOs/database
│   ├── permission/          # per-API permission sets
│   ├── scan/                # MediaStoreScanner, SafScanner, FileScanner
│   ├── recovery/            # RecoveryEngine (SAF copy)
│   └── settings/            # SharedPreferences store
└── ui/
    ├── RecoveryViewModel.kt
    ├── theme/
    └── screens/             # Home, Scan, Results, Preview, History, Settings
```

## Roadmap — advanced techniques

1. **Phase 2 — smarter non-root recovery — ✅ implemented:** magic-byte MIME sniffing,
   truncated/corrupt detection (JPEG/PNG/PDF/ZIP end markers, MP4 box structure), type-mismatch
   detection, trailing-data trimming on recovery, thumbnail-cache folder shortcuts
   (DCIM `.thumbnails` via hidden-file scanning), incremental rescan.
2. **Phase 3 — Expert (root) mode — ⛔ not applicable non-root:** raw block-device access is
   blocked by Android on stock devices. The non-root equivalent is Phase 4.
3. **Phase 4 — disk-image carving — ✅ implemented (non-root):** import a disk image
   (`.img`/`.dd`) through the system picker and carve embedded JPEG/PNG/MP4/PDF/ZIP files
   on-device by signature; recovery extracts exactly the carved segment. A PC companion or
   NDK carver can be added later if very large images need faster scanning.

## CI/CD

GitHub Actions (`.github/workflows/android-ci.yml`) runs unit tests, lint and
debug+release APK builds on every push/PR to `main`, uploads the APKs and reports
as workflow artifacts, and publishes a GitHub Release with the APK when a `v*` tag is pushed.
