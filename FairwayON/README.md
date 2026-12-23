# Fairway ON

A golf GPS, scorecard and swing-video app for Android 15+ (built for a OnePlus 13R).

## Building

GitHub Actions builds the app on every push to `main` (see `.github/workflows/build.yml`).
The APK appears under the run's **Artifacts** as `fairway-on-apk`.

The build needs two repository secrets (Settings > Secrets and variables > Actions):
- `FAIRWAY_KEYSTORE_BASE64`: the signing key, base64-encoded
- `FAIRWAY_KEYSTORE_PASSWORD`: its password

Every build is signed with this same key, so a new APK installs over the old one and keeps your data.
Keep a copy of the key: if it is lost, the next build can only be installed after uninstalling, which erases your rounds.

## Installing on the phone

1. Download the `fairway-on-apk` artifact from the latest run and unzip it.
2. Copy `app-debug.apk` to the phone (OneDrive, email or USB) and tap it.
3. When asked, allow that app to install unknown apps, then tap Install.

## Notes
- Location is used only while the app is on screen, so no background location permission is needed.
- No course data is bundled. Add a course, then map each green as you play (ask the course if unsure it is allowed).
- To test: GPS against a known distance, data surviving a restart, and battery use over 9 holes
  with OnePlus battery optimization on.
