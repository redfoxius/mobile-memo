# Changelog

The version shown in **Settings → About**. Every build also has a build number (the CI run).

## 0.7.3 — 2026-12-20

- Fixed: the app crashed on return when it had been locked with a note open. The crash also left the fingerprint dialog stuck, so it stopped appearing until another app used the fingerprint
- Diagnostics now record why the previous run of the app ended (crash, freeze, low memory) and where a crash happened in the code, to find a crash after locking from an open note

## 0.7.2 — 2026-12-20

- Fixed: after the app locked, unlocking could fail (the fingerprint was accepted but the app stayed locked) and the fingerprint prompt then stopped appearing
- The fingerprint dialog is shown only once the app is really on screen, and is closed if the app goes to the background while it is open (it could get stuck and block later prompts until another app used the fingerprint)
- Updated the biometric library to 1.2.0-alpha05, which fixes prompts that stop appearing
- The app now locks only when none of its screens is visible, with a short pause right after unlocking, so the fingerprint dialog itself can't lock it again
- Diagnostics on the lock screen: a log of lock and unlock events (no notes or passwords) to copy into a bug report

## 0.7.1 — 2026-12-20

- Locking now closes the encrypted database instead of only hiding the screen: open drafts are saved, sync and backup finish, then the database is closed and the keys held for it are overwritten
- The app locks as soon as you leave it (before, after 60 s in the background), so the database isn't left open while the app sits in the background; the lock button no longer asks for the fingerprint right away
- SQLCipher wipes its own memory buffers (`cipher_memory_security`)

## 0.7.0 — 2026-12-20

First release with a maintained version number (earlier builds were numbered `0.1.<build>`).

- Notes with Markdown and checkboxes that can be ticked in place
- To-do list
- Secrets: logins and passwords with a generator, copy with clipboard auto-clear
- Tags, pinning and a 30-day trash for notes and secrets
- Photo attachments stored encrypted
- Biometric or screen-lock unlock; database encrypted with SQLCipher, key in the Android Keystore
- Encrypted backups: manual export/import and automatic backups to a chosen folder
- Offline sync between devices through a folder synced by Syncthing, Nextcloud or similar
- Import and export of secrets with KeePass (`.kdbx`) and Bitwarden (`.json`, `.csv`)
- Save text and photos from other apps through Share
- About screen with the installed version and this feature list
- English and Ukrainian, with a language switch in Settings (and in Android 13+ app language settings)
- Reproducible release builds, released as tagged versions (`v0.7.0`) with `mobile-memo-0.7.0.apk`
