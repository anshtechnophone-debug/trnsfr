# XYRON PhotoSync

XYRON PhotoSync is an Android app for a user-controlled, one-time backup of files the phone owner explicitly selects.

## Android app

The app provides:

- A server URL field and one-time device pairing code.
- Pairing with the private Telegram bot using a short-lived code.
- Android's system document picker for selecting specific photos and videos.
- A visible list of selected filenames and total size before transfer.
- An explicit confirmation before any upload starts.
- Sequential uploads with progress feedback and cancellation.
- A local option to clear the saved pairing token.

The app does not scan the gallery in the background, continuously sync media, or upload files automatically. Only files selected in the picker and confirmed by the user are sent.

## Backend and Telegram destination

The FastAPI backend authenticates paired devices and forwards each uploaded file to the Telegram chat configured by the backend owner. The Telegram bot's owner-only private commands are:

- `/pair` — generate a one-time pairing code (valid for 10 minutes).
- `/devices` — list active paired devices.
- `/revoke` — revoke all paired devices.
- `/revoke DEVICE_ID` — revoke one device.

The bot token belongs only on the server. Never place it in the Android app or commit it to this repository.

See [server/README.md](server/README.md) for the API contract, environment configuration, and VPS deployment instructions.

## Build the APK with GitHub Actions

The workflow at `.github/workflows/android.yml` builds a debug APK on pushes to `main` and on manual workflow dispatch.

1. Open the repository's **Actions** tab.
2. Select **Build Android APK** and open the latest successful run.
3. Under **Artifacts**, download `XYRON-PhotoSync-debug-apk`.
4. Extract the ZIP and install `app-debug.apk` on your Android device.

## Connection requirements

The Android app requires an HTTPS server URL. The backend should be reachable through a correctly configured HTTPS reverse proxy. Pairing and uploads will not work until the server URL is reachable and has a valid TLS certificate.
