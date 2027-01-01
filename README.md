# Mobile Memo

A simple Android app for notes, to-dos and secrets (passwords, PINs, keys). Everything stays on the device, encrypted, and opens with your fingerprint, face or screen lock.

## Features

- **Notes**: create, edit and delete with undo; search by title and text
- **To-do**: quick add, mark as done, delete, clear completed
- **Secrets**: name, login, password, website, notes; show/hide, copy (also straight from the list), password generator, search
- Unlock with biometrics or the device PIN, pattern or password
- Locks as soon as you leave the app (or with the lock button), and closes the encrypted database
- Encrypted backups: manual export/import and automatic backups to a folder you choose
- Move secrets to and from KeePass (`.kdbx`) and Bitwarden (`.json`, `.csv`)
- Tags, pinning and a trash for notes and secrets
- Markdown in notes, with checkboxes you can tick in place
- Photo attachments (e.g. document scans) on notes and secrets, stored encrypted
- Save text and photos from other apps with **Share → Save as note**
- Offline sync between devices through a folder that Syncthing or Nextcloud already syncs
- Material 3 with dynamic colors (Android 12+) and dark theme
- English and Ukrainian UI: follows the system language or can be switched in **Settings → Language** (on Android 13+ also in the system's app language settings)

## Security

How it works:

1. The whole database (notes, to-dos, secrets) is encrypted with **SQLCipher** (AES-256).
2. The database passphrase is 32 random bytes. On disk it exists only encrypted by an **AES-256-GCM key from the Android Keystore**. On devices with a TEE or StrongBox this key never leaves the secure hardware.
3. The Keystore key is created with `setUserAuthenticationRequired(true)`: the system lets the app use it only for 30 s after a successful Class 3 (Strong) biometric check or the device PIN/password. So unlocking is not just a screen in front of the data: without authentication the database cannot be decrypted at all.
4. `FLAG_SECURE`: no screenshots, screen recording or previews in Recents.
5. Android backup is disabled (`allowBackup=false`), so data never goes to Google's cloud backup.
6. Copied passwords are flagged as sensitive (Android 13+ hides them in the clipboard preview) and are wiped from the clipboard after 45 s.
7. **Locking ends the session.** Leaving the app (or the lock button) saves open drafts, lets sync and backup finish, drops every screen's state, closes the database and overwrites the keys kept for it (the database passphrase and the photo key); decoded photos are dropped from memory. SQLCipher runs with `cipher_memory_security`, so it wipes its own buffers too. Until the next fingerprint or PIN, nothing in the app can read the data. Opening the file picker or camera from within the app doesn't lock it. The lock is immediate rather than after a delay because Android freezes background apps, so a delayed lock might not happen until the app is opened again.

What it protects against:

- a stolen or lost phone that is locked;
- copying the app's files (root, ADB, reading flash memory): without the Keystore key the database is unreadable;
- someone picking up your unlocked phone: the app asks for biometrics or the PIN.

What it does **not** protect against:

- malware with root access **on the same device** while the app is unlocked and open on screen;
- memory forensics right after locking: the app drops its references to decrypted data and overwrites the keys, but text that was shown on screen can stay in memory until Android reuses it (Java strings can't be wiped on demand);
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

- **Releases**: each version `X.Y.Z` has a GitHub release [`vX.Y.Z`](https://github.com/redfoxius/mobile-memo/releases) with `mobile-memo-X.Y.Z.apk` and its SHA-256.
- **Test builds**: the newest build from `main` is always at **[mobile-memo.apk](https://github.com/redfoxius/mobile-memo/releases/download/latest/mobile-memo.apk)** (pre-release [`latest`](https://github.com/redfoxius/mobile-memo/releases/tag/latest)), replaced on every push to `main`.

Open the APK on the phone and allow installing from the browser. Both are signed with the same key, so either can update the other.

CI builds APKs only for pushes to `main` and for release tags (changes to documentation alone run nothing). Pull requests run nothing: run `./gradlew testDebugUnitTest lintDebug` locally first.

### Reproducible builds

Release APKs are [reproducible](https://f-droid.org/docs/Reproducible_Builds/): the same tagged commit always gives the same bytes, so anyone (F-Droid included) can check that the published APK was built from this source.

- Pinned tools: Gradle 8.11.1 with its SHA-256 checked, JDK 17 (Temurin), build-tools 35.0.0 for the build.
- No sources of randomness in the APK: the baseline profile isn't generated, SQLCipher's `.so` files aren't stripped, version numbers are in the code (not from CI), and releases are built from a clean checkout of the tag.
- The APK is built unsigned and signed afterwards with `apksigner` from build-tools **34** (newer ones can produce APKs F-Droid's tools can't verify). CI checks the signing certificate.
- Every CI build is rebuilt from scratch in a second job (another runner, another directory, no Gradle cache). The two unsigned APKs must be identical, and copying our signature onto the rebuilt APK with `apksigcopier` must give our signed APK byte for byte, which is exactly the check F-Droid does. Otherwise the build fails and shows a `diffoscope` diff.

Signing certificate SHA-256: `59e0feab75c0ccae8f042c776c8c6f27c31653acf8ccb755fa0e58ea3594c0fa`

### Signing key (one-time setup)

For new builds to **update** the installed app instead of requiring a reinstall (which erases the encrypted data), every build has to be signed with the same key. Create one locally:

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

and put the new certificate's SHA-256 in `SIGNING_CERT_SHA256` in the workflow. Without the secrets the build fails. Keep the `.jks` file somewhere safe: without it, updates are impossible.

## Tech stack

Kotlin, Jetpack Compose (Material 3), Room + SQLCipher, AndroidX Biometric, Android Keystore, [kotpass](https://github.com/keemobile/kotpass) for KeePass files, ViewModel + StateFlow. minSdk 26, targetSdk 36.

## Building

```bash
./gradlew assembleDebug     # debug APK, signed with the local debug key
./gradlew assembleRelease   # unsigned release APK, the one CI signs and publishes
```

The debug APK ends up in `app/build/outputs/apk/debug/`. You can also open the project in Android Studio and run the `app` configuration. The device or emulator needs a screen lock (PIN, pattern or password).

## Releasing

1. In a pull request: bump `versionName` **and** `versionCode` in `app/build.gradle.kts` ([semantic versioning](https://semver.org); `versionCode = major × 10000 + minor × 100 + patch`, e.g. 0.7.1 → 701), add a section to [`CHANGELOG.md`](CHANGELOG.md), and update the feature list in `app/src/main/res/values/about.xml` and `values-uk/about.xml` if what the app can do has changed (shown under **Settings → About**).
   Check this before merging with `python3 scripts/check_release_metadata.py --base origin/main` (CI runs the script without `--base` after the merge): `versionCode` must match `versionName`, `CHANGELOG.md` must have a section for that version, both feature lists must have the same items, and the version can't go down.
2. Merge it, then start the release in **one** of two ways:
   - **From the command line**: tag the merge commit and push the tag:

     ```bash
     git fetch origin main
     git tag -a v0.7.1 -m "Mobile Memo 0.7.1" origin/main && git push origin v0.7.1
     ```

   - **In GitHub's web UI** (works from a phone): **Releases → Draft a new release**, type the new tag `v0.7.1`, target `main`, and **Publish**. Title and description can stay empty.
3. CI checks that the tag matches `versionName`, builds and verifies the APK and attaches `mobile-memo-0.7.1.apk` (and its SHA-256) to release `v0.7.1`. An empty title becomes "Mobile Memo 0.7.1" and empty notes are filled from the changelog section; whatever you typed in the web UI is kept. If the tag doesn't match `versionName`, the build fails and nothing is attached: delete that release and tag, fix the version, and try again.

### F-Droid (later)

Because the builds are reproducible, F-Droid can publish **our** signed APK instead of signing its own: in the app's `fdroiddata` metadata, `Binaries` points at the release APK (`https://github.com/redfoxius/mobile-memo/releases/download/v%v/mobile-memo-%v.apk`) and `AllowedAPKSigningKeys` is the certificate SHA-256 above. F-Droid then builds each version itself and publishes our APK only if its build matches.

### Google Play (if ever)

Nothing here blocks Play. Two things to decide then: Play takes an app bundle (`./gradlew bundleRelease`, an `.aab`) rather than an APK, and to let users move between Play and GitHub/F-Droid installs without reinstalling (which would erase their data), choose **"use your own app signing key"** in Play App Signing and give it this same key, instead of a key Google generates.

## License

[MIT](LICENSE)
