# XYRON PhotoSync backend

This backend pairs an Android device using a one-time code and forwards only files explicitly selected and confirmed in the app to the owner's private Telegram chat.

## Environment

The file `/opt/xyron-photosync/.env` must contain:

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

## VPS deployment

The deployment layout used by the supplied systemd unit is:

- Source: `/opt/xyron-photosync/app`
- Virtual environment: `/opt/xyron-photosync/.venv`
- Environment: `/opt/xyron-photosync/.env`
- Database: `/opt/xyron-photosync/data/photosync.sqlite3`

Clone the public repository into the `app` directory, create the virtual environment, and install `server/requirements.txt`. Create a dedicated `photosync` system user, give it ownership of the source, virtual environment and data directory, and make the environment file readable only by root and the `photosync` group. Install the supplied `server/xyron-photosync.service` as `/etc/systemd/system/xyron-photosync.service`.

The API listens only on `127.0.0.1:8765`. Put Caddy in front of it and use a hostname that resolves to the VPS with automatic HTTPS. The supplied `server/Caddyfile.example` demonstrates an `sslip.io` hostname; replace the example IP with the VPS public IPv4 address. Ensure inbound TCP ports 80 and 443 are allowed by the VPS firewall and provider firewall.

The default per-file limit is 45 MiB. Change `MAX_FILE_BYTES` only after checking the Telegram Bot API upload limits in use.
