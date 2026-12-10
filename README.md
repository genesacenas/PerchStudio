# Perch

Floating "Dynamic Island" pill and glass dock for Android. Native Java, no Gradle, no libraries.

## v0.1 features
- Floating pill at the top: tap to expand, tap outside to collapse
- Music tab: now playing, artwork, progress, prev / play-pause / next (any media app)
- Notes tab: add and delete notes (SQLite)
- Glass dock at the bottom: your chosen apps; ChatGPT, Claude and Gemini are the default if installed

## Setup on the phone
1. Display over other apps
2. Notification access (lets Perch read the active media session)
3. Notifications (Android 13+)
4. Start Perch

## Build
Local: `ANDROID_HOME=/path/to/sdk ./build.sh` -> `build/Perch.apk`
GitHub: push to main (artifact "Perch-apk"), or tag `v0.1.0` to publish a release.
Optional secrets for a permanent signing key: KEYSTORE_B64, KEYSTORE_PASS, KEY_ALIAS.
