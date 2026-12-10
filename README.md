# XYRON Data Transfer

Transfer existing media from one Android phone to the configured Telegram destination. The app does not open the camera or capture new pictures. Nothing uploads until the user taps **Send Data** and confirms.

## Transfer order
1. Camera photos
2. Camera videos
3. Screenshots
4. Other photos
5. Other videos

The app requests media access, scans accessible MediaStore items, displays the count, and asks for confirmation. Android's selected-media permission may restrict the scan to the items the user selected.

## Backend
The FastAPI backend accepts uploads from the app and forwards them to the configured Telegram chat. The bot token and destination chat ID stay on the backend. Files are temporarily stored and deleted after delivery. Current per-file limit is 49 MiB. The upload endpoint has no pairing/login step; protect the API with server-side rate limits and keep the endpoint private to this app where possible.

Set server environment variables BOT_TOKEN and OWNER_CHAT_ID. The destination account must open the bot and press Start first.

Run:
```bash
cd server
python3 -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
export BOT_TOKEN='...'
export OWNER_CHAT_ID='...'
uvicorn main:app --host 127.0.0.1 --port 8765
```

Put the API behind valid HTTPS. Never expose plain HTTP publicly or commit real credentials.

## Android
1. Install the app.
2. Tap **Scan media** and grant the media access you want.
3. Review the count, tap **Send Data**, and confirm.
4. Keep the app open while the transfer runs.

The app is configured to use `https://147.135.130.116.sslip.io`; no URL or pairing code is entered on the phone.

Files are sent as Telegram documents to preserve originals. The current client is foreground-only.

## Build
GitHub Actions builds a debug APK on pushes to main. Download the APK artifact from the latest successful workflow run.
