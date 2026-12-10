# XYRON PhotoSync

Transfer accessible photos and videos from your Android phone to your configured Telegram destination.

## App flow

1. Open XYRON PhotoSync.
2. Grant Android photo/video access when prompted.
3. Tap **Send**. The transfer starts immediately; there is no scan button, pairing, code, or confirmation dialog.

The app scans accessible media automatically after permission is granted. Transfer order:
1. Camera photos
2. Camera videos
3. Screenshots
4. Other photos
5. Other videos

Android 14 and newer can grant access to only selected photos/videos. In that case, only media Android exposes to the app can be transferred. Choose full photo/video access in Android's permission prompt to include the full accessible library.

## Backend

The FastAPI backend accepts uploads at `/v1/upload` and forwards them to the configured Telegram chat. The Telegram bot token and destination chat ID stay on the VPS, not in the APK. Files are temporarily stored and deleted after delivery. Current per-file limit is 49 MiB.

Set server environment variables `BOT_TOKEN` and `OWNER_CHAT_ID`. The destination Telegram account must open the bot and press Start first.

Put the API behind valid HTTPS. Never expose plain HTTP publicly or commit real credentials. The current upload route has no pairing/login flow; apply server-side abuse controls such as request-size limits and rate limiting before making it broadly accessible.

## Android

The app is configured to use `https://147.135.130.116.sslip.io`. No server URL, pairing code, or device registration is required on the phone. Files are sent as Telegram documents to preserve originals. Keep the app open while the foreground transfer runs.

## Build

GitHub Actions builds a debug APK on pushes to `main`. Download the `XYRON-PhotoSync-debug-apk` artifact from the latest successful workflow run.
