# XYRON PhotoSync

XYRON PhotoSync is a consent-based Android camera and photo-sharing app.

## How it works

1. The app requests Android camera permission.
2. You open the camera preview and tap **Take Photo**.
3. You review the captured photo.
4. Only after tapping **Send** does Android open the share chooser. Choose Telegram and select the intended bot chat yourself.

The app does not capture photos automatically, run a background camera, or send anything without a separate tap on **Send**. You can deny or revoke camera permission at any time in Android Settings.

## Telegram bot delivery

This version uses Android's share sheet. You select Telegram and the bot conversation yourself. It does not contain a Telegram bot token. A direct bot-forwarding integration would require a separate authenticated HTTPS backend; putting a bot token in an APK would expose it to anyone who extracts the app.

## Build

The workflow at `.github/workflows/android.yml` builds a debug APK on pushes to `main` and on manual workflow dispatch.

1. Open the repository's **Actions** tab.
2. Select **Build Android APK** and open the latest successful run.
3. Under **Artifacts**, download `XYRON-PhotoSync-debug-apk`.
4. Extract the ZIP and install `app-debug.apk` on an Android device.
