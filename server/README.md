# XYRON PhotoSync backend

This backend pairs an Android device using a one-time code and forwards only files explicitly selected and confirmed in the app to the owner's private Telegram chat.

## Environment

Create `/opt/xyron-photosync/.env` with:

```env
BOT_TOKEN=your_bot_token
OWNER_CHAT_ID=8032922682
MAX_FILE_BYTES=47185920
```

Keep this file private. Never commit it or put the bot token in the Android app.

## API contract

- `GET /health` — health check.
- `POST /api/pair` JSON `{"code":"ONE_TIME_CODE","device_name":"Android phone"}` — consumes a one-use 10-minute code and returns a device token.
- `POST /api/upload` — multipart field `file`, authenticated with `Authorization: Bearer DEVICE_TOKEN`. The server forwards that one selected file to the configured owner chat.

The bot accepts owner-only private commands:

- `/pair` — create a one-use pairing code valid for 10 minutes.
- `/devices` — list active paired devices.
- `/revoke` — revoke all paired devices.
- `/revoke DEVICE_ID` — revoke one paired device.

SQLite stores only pairing-code hashes and device-token hashes. Uploaded media is forwarded to Telegram and is not intentionally retained by the application. The Android app requires HTTPS and asks the user to confirm before sending.

## Run

Install dependencies from `server/requirements.txt`, then run:

```bash
uvicorn main:app --host 127.0.0.1 --port 8765
```

The default per-file limit is 45 MiB to stay below common Telegram Bot API upload limits. Change `MAX_FILE_BYTES` only after checking the Telegram API limits in use.
