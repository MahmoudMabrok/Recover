# Privacy Policy — Mo3ta-Recover

_Last updated: 2026-12-16_

Mo3ta-Recover (`top.mo3ta.recover`) is an on-device data-recovery tool. It is
designed so that your files never leave your device.

## What the app accesses

- **Media and files you grant access to.** With the permissions you approve
  (`READ_MEDIA_IMAGES/VIDEO/AUDIO`, `READ_EXTERNAL_STORAGE` on older Android, or
  folders you pick through the system file picker), the app reads file names,
  sizes, dates, MIME types and file contents to find and recover data.
- **A recovery folder you choose.** Recovered copies are written only to the
  folder you select, inside a `Mo3ta-Recover/` subfolder.

## What the app does NOT do

- No accounts, sign-in or user profiles.
- No analytics, advertising or crash-reporting SDKs.
- No network requests. The app does not upload, transmit or sell any data.
- No access to contacts, location, microphone, camera or SMS.
- Originals are never moved or deleted; recovery only copies.

## Where data is stored

- The scan index (file names, sizes, hashes and integrity results) is stored in a
  local Room/SQLite database on your device.
- Temporary carved-file previews are written to the app cache and can be removed
  at any time by clearing scan results or clearing app storage.
- Nothing is backed up to a server. Android's standard app backup may include the
  local database if you have device backup enabled; you can disable it in system
  settings.

## Permissions

Permissions are requested progressively and only when needed. You can revoke
them at any time in Android Settings. Folder access granted through the system
picker is persisted only for the folders you selected and can be removed in the
app's Settings screen.

## Children

The app is a general-purpose utility and is not directed at children.

## Changes

Any change to this policy will be published in this repository.

## Contact

Questions or requests: open an issue at
<https://github.com/MahmoudMabrok/Recover/issues>.
