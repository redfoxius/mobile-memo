# Changelog

The version shown in **Settings → About**. Every build also has a build number (the CI run).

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
