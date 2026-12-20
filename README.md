# Mobile Memo

A simple Android app for notes, to-dos and secrets (passwords, PINs, keys). Everything stays on the device, encrypted, and opens with your fingerprint, face or screen lock.

## Features

- **Notes**: create, edit and delete with undo; search by title and text
- **To-do**: quick add, mark as done, delete, clear completed
- **Secrets**: name, login, password, website, notes; show/hide, copy (also straight from the list), password generator, search
- Unlock with biometrics or the device PIN, pattern or password
- Auto-lock after 60 s in the background, plus a manual lock button
- Encrypted backups: manual export/import and automatic backups to a folder you choose
- Move secrets to and from KeePass (`.kdbx`) and Bitwarden (`.json`, `.csv`)
- Tags, pinning and a trash for notes and secrets
- Markdown in notes, with checkboxes you can tick in place
- Photo attachments (e.g. document scans) on notes and secrets, stored encrypted
- Save text and photos from other apps with **Share → Save as note**
- Offline sync between devices through a folder that Syncthing or Nextcloud already syncs
- Material 3 with dynamic colors (Android 12+) and dark theme; English and Ukrainian UI

## Security

How it works:

1. The whole database (notes, to-dos, secrets) is encrypted with **SQLCipher** (AES-256).
2. The database passphrase is 32 random bytes. On disk it exists only encrypted by an **AES-256-GCM key from the Android Keystore**. On devices with a TEE or StrongBox this key never leaves the secure hardware.
3. The Keystore key is created with `setUserAuthenticationRequired(true)`: the system lets the app use it only for 30 s after a successful Class 3 (Strong) biometric check or the device PIN/password. So unlocking is not just a screen in front of the data: without authentication the database cannot be decrypted at all.
4. `FLAG_SECURE`: no screenshots, screen recording or previews in Recents.
5. Android backup is disabled (`allowBackup=false`), so data never goes to Google's cloud backup.
6. Copied passwords are flagged as sensitive (Android 13+ hides them in the clipboard preview) and are wiped from the clipboard after 45 s.

What it protects against:

- a stolen or lost phone that is locked;
- copying the app's files (root, ADB, reading flash memory): without the Keystore key the database is unreadable;
- someone picking up your unlocked phone: the app asks for biometrics or the PIN.

What it does **not** protect against:

- malware with root access **on the same device** while the app is unlocked: as long as the process is alive, the decrypted database is open in memory;
- someone who knows your phone's PIN: the PIN unlocks the app too;
- apps that can read the clipboard during the 45 s a copied password stays there;
- a weak device PIN: the Keystore protection is only as strong as the screen lock (though hardware rate-limiting helps a lot).

⚠️ **Data loss.** The key lives only on this device. Turning off the screen lock, a factory reset or uninstalling the app makes Android destroy the key, and the data cannot be recovered. Turn on automatic backups (see below) and keep the backup folder synced off the phone.

This is basic, "personal notebook" level protection. For important passwords, audited managers such as Bitwarden or KeePassDX, which also offer sync and backups, are a better fit.

## Backups

Everything is under **⚙ Settings & backups**.

### Automatic backups

Choose a folder and a backup password, then turn on **Back up automatically** (daily or weekly). Backups are regular `.mmbak` files named `mobile-memo-auto-<date>.mmbak`, and they restore with **Import** and the backup password on any device.

- The database can only be read while the app is unlocked (its key needs your fingerprint or PIN), so there is no background job: a backup that is due is made when you unlock the app or leave it.
- If nothing changed since the last backup, no new file is written. The 10 newest automatic backups are kept; other files in the folder are never touched.
- So that the password isn't needed each time, a key derived from it (PBKDF2, see below) is stored inside the encrypted database. It is as safe as the rest of your data.
- To survive losing the phone, pick a folder that is synced elsewhere (for example with Syncthing, Nextcloud or a cloud drive app that exposes folders to Android).

### Backup file format

`.mmbak`: `"MMEMO"`, a version byte, the PBKDF2 iteration count, a 16-byte salt and a 12-byte IV, followed by the AES-256-GCM-encrypted JSON. The key is derived with PBKDF2-HMAC-SHA256 (600,000 iterations), and the header is authenticated as GCM associated data. Manual **Import** adds the file's notes, to-dos and secrets to the existing ones; nothing is overwritten. The password cannot be recovered. Anyone who has a backup file can try to guess its password offline, so use a long one.

## Photo attachments

Notes and secrets can hold photos, for example scans of documents: take one with the camera or pick from the gallery (several at once), or share photos from another app.

- Each photo is re-encoded as JPEG (at most 2048 px on the long side), which also removes EXIF data such as GPS location, and stored as its own AES-256-GCM-encrypted file in the app's private storage. The key is random and lives inside the encrypted database, so photos can only be read while the app is unlocked. Nothing is written to the gallery or a shared folder; a camera photo is deleted as soon as it is encrypted.
- Photos are viewed inside the app (pinch to zoom, double tap to reset); screenshots are blocked there as everywhere in the app.
- Photos are included in backups (manual and automatic), so `.mmbak` files grow with them.
- They are **not** synced between devices (the sync file stays small); a note synced to another device arrives without its photos.

## Sync between devices

**⚙ Settings & backups → Sync between devices.** Choose a folder that another app already keeps in sync between your devices (Syncthing, the Nextcloud app, or similar) and set the same sync password on each device. Mobile Memo itself never connects to the internet.

- The app keeps one encrypted file there, `mobile-memo.sync`, in the same container format as backups (PBKDF2 + AES-256-GCM). On a second device, the password must open the existing file; its salt is reused, so every device derives the same key.
- Every note, task and secret has a stable id. When syncing, the newest change to each item wins; deleting an item leaves a tombstone so the deletion reaches other devices (tombstones are kept for 180 days). Trash, tags and pins sync like any other change.
- The file is only rewritten when the merge changed something, so the sync tool doesn't see needless new versions. Conflict copies made by Syncthing (`*.sync-conflict-*`) or Nextcloud (`(conflicted copy …)`) are merged in and then removed.
- Like automatic backups, sync runs when you unlock or leave the app (the data can only be read while unlocked), and with **Sync now**.
- Device clocks should be roughly right: "newest" is decided by each device's time.

## Moving secrets to and from KeePass and Bitwarden

**Import** (duplicates with the same name, login and password are skipped):

| Source | File |
|---|---|
| KeePass, KeePassXC, KeePassDX | `.kdbx` (KDBX 3 and 4), password only (key files are not supported) |
| Bitwarden | `.json`, unencrypted or "password protected" (PBKDF2) |
| Bitwarden, KeePassXC and others | `.csv` |

Logins become secrets; Bitwarden secure notes become secrets with just a name and notes. Extra fields (TOTP, custom fields, additional URLs) are added to the notes, so nothing is lost. Bitwarden cards and identities, and KeePass's recycle bin, are skipped. Not supported: Bitwarden "account restricted" exports and password-protected exports that use Argon2id; export from Bitwarden as `.json` or `.csv` instead.

**Export** is always encrypted with a password you choose, never plain text:

- **KeePass** `.kdbx` (KDBX 4, AES-256 with Argon2d), opens in KeePass, KeePassXC and KeePassDX;
- **Bitwarden** "password protected" `.json` (PBKDF2-SHA256, 600,000 iterations); in Bitwarden choose **Import data → Bitwarden (json)** and enter the password.

## Installing

The latest APK is always at one link: **[mobile-memo.apk](https://github.com/redfoxius/mobile-memo/releases/download/latest/mobile-memo.apk)** (release [`latest`](https://github.com/redfoxius/mobile-memo/releases/tag/latest)). Open it on the phone and allow installing from the browser.

GitHub Actions builds it only on pushes to `main` (changes to documentation alone don't trigger a build) and replaces the previous release, so there is always exactly one build. Pull requests only run unit tests and lint, without building an APK. The newest build is also kept as the `mobile-memo-apk` artifact; older artifacts are deleted automatically.

### Signing key (one-time setup)

For new builds to **update** the installed app instead of requiring a reinstall (which erases the encrypted data), CI has to sign them with the same key. Create one locally:

```bash
keytool -genkeypair -v -keystore mobile-memo.jks -alias mobile-memo \
  -keyalg RSA -keysize 4096 -validity 10000
base64 -i mobile-memo.jks | pbcopy   # macOS: copy the base64 to the clipboard
```

Then add these secrets under **Settings → Secrets and variables → Actions**:

| Secret | Value |
|---|---|
| `SIGNING_KEYSTORE_BASE64` | `mobile-memo.jks`, base64-encoded |
| `SIGNING_STORE_PASSWORD` | keystore password |
| `SIGNING_KEY_ALIAS` | `mobile-memo` |
| `SIGNING_KEY_PASSWORD` | key password |

Without the secrets, CI builds a debug APK with a throwaway key: it installs, but the next build cannot update it. Keep the `.jks` file somewhere safe: without it, updates are impossible.

## Tech stack

Kotlin, Jetpack Compose (Material 3), Room + SQLCipher, AndroidX Biometric, Android Keystore, [kotpass](https://github.com/keemobile/kotpass) for KeePass files, ViewModel + StateFlow. minSdk 26, targetSdk 36.

## Building

```bash
./gradlew assembleDebug
```

The APK ends up in `app/build/outputs/apk/debug/`. You can also open the project in Android Studio and run the `app` configuration. The device or emulator needs a screen lock (PIN, pattern or password).

## Releasing

Every push to `main` publishes a build, but the version shown to users changes only when you release one on purpose:

1. Bump `versionName` in `app/build.gradle.kts` ([semantic versioning](https://semver.org): new features → minor, fixes → patch).
2. Add a section to [`CHANGELOG.md`](CHANGELOG.md).
3. Update the feature list in `app/src/main/res/values/about.xml` and `values-uk/about.xml` if what the app can do has changed. It is shown under **Settings → About**.

Do all three in the same pull request as the change. `versionCode` comes from the CI run number, so it needs no attention.

## License

[MIT](LICENSE)
