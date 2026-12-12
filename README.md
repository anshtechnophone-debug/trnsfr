# XYRON PhotoSync

Transfer accessible photos and videos from your Android phone to your configured Telegram destination.

## App flow

1. Open XYRON PhotoSync.
2. Grant Android photo/video access when prompted.
3. Tap **Send**. The app scans accessible media automatically and starts uploading.

Transfer order:
1. Camera photos
2. Camera videos
3. Screenshots
4. Other photos
5. Other videos

Android 14 and newer can grant access to only selected photos/videos. In that case, only media Android exposes to the app can be transferred. Choose full photo/video access in Android's permission prompt to include the full accessible library.

## Fast transfer pipeline

- Android streams directly from MediaStore to OkHttp; it does not create a second local cache copy.
- Up to 6 uploads run concurrently. The limit is intentionally bounded to avoid overwhelming mobile networks and the VPS.
- The VPS stages accepted files temporarily and stores queue metadata in SQLite (the image/video bytes are not stored inside the database).
- A background worker sends photos in batches of up to 10 using Telegram document media groups, preserving original files rather than sending compressed photo previews.
- Videos are delivered individually as documents.
- The bot sends a Telegram progress message after each successfully delivered photo batch.
- Staged files are deleted after Telegram confirms delivery. Transient Telegram failures stay queued and are retried with backoff.

The 49 MiB per-file limit remains in place. The default queued-storage limit is 1 GiB; configure it with `PHOTOSYNC_MAX_QUEUE_BYTES`.

## Backend configuration

Set these server environment variables:

- `BOT_TOKEN`: Telegram bot token.
- `OWNER_CHAT_ID`: destination chat ID. The destination account must open the bot and press Start first.
- `PHOTOSYNC_DATA_DIR` (optional): persistent writable directory for SQLite and staged files. Defaults to `data` relative to the server working directory.
- `PHOTOSYNC_MAX_QUEUE_BYTES` (optional): maximum bytes allowed in queued/processing jobs. Defaults to 1 GiB.

Keep `PHOTOSYNC_DATA_DIR` on persistent disk and make it writable by the service user. Back up the SQLite database if delivery history matters. The worker starts with the FastAPI application, so run one application worker process; multiple Uvicorn worker processes would each start a delivery worker.

Put the API behind valid HTTPS. Never expose plain HTTP publicly or commit real credentials. **The upload route still has no pairing/login authentication.** Before making it broadly accessible, add a device-authentication mechanism and server-side rate limiting; the queue size limit is only a storage safeguard, not authentication.

## Android

The app uses `https://m9qsr.aiccloud.online`. The Telegram bot token and destination chat ID stay on the VPS, not in the APK. Keep the app open while the foreground upload runs. Once files are accepted by the VPS, Telegram delivery continues in the backend worker.

## Build

GitHub Actions builds a debug APK on pushes to `main` and pull requests targeting `main`. Download the `XYRON-PhotoSync-debug-apk` artifact from the successful workflow run.
