# XYRON PhotoSync

XYRON PhotoSync is a status-only Android application.

## What the app does

- Displays the XYRON PhotoSync status screen.
- Clearly reports that no transfer is active.
- Explains that the app does not access photos, videos, or other files.

## What the app does not do

- No photo or video picker.
- No gallery or storage permissions.
- No file uploads or background transfers.
- No Telegram bot, pairing, server connection, or backend.
- No network permission.

The app is intentionally offline and does not collect or transmit user data.

## Build the APK with GitHub Actions

The workflow at `.github/workflows/android.yml` builds a debug APK on pushes to `main` and on manual workflow dispatch.

1. Open the repository's **Actions** tab.
2. Select **Build Android APK** and open the latest successful run.
3. Under **Artifacts**, download `XYRON-PhotoSync-debug-apk`.
4. Extract the ZIP and install `app-debug.apk` on an Android device.
