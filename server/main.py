import asyncio
import hashlib
import logging
import os
import secrets
import sqlite3
import time
from contextlib import asynccontextmanager, contextmanager
from pathlib import Path

import httpx
from dotenv import load_dotenv
from fastapi import FastAPI, File, Header, HTTPException, UploadFile
from pydantic import BaseModel, Field

BASE_DIR = Path(__file__).resolve().parent
load_dotenv(BASE_DIR.parent / ".env")
load_dotenv("/opt/xyron-photosync/.env")

BOT_TOKEN = os.getenv("BOT_TOKEN", "").strip()
OWNER_CHAT_ID = os.getenv("OWNER_CHAT_ID", "").strip()
MAX_FILE_BYTES = int(os.getenv("MAX_FILE_BYTES", str(45 * 1024 * 1024)))
DB_PATH = Path(os.getenv("DB_PATH", str(BASE_DIR.parent / "data" / "photosync.sqlite3")))
TELEGRAM_API = f"https://api.telegram.org/bot{BOT_TOKEN}"
ALLOWED_EXTENSIONS = {
    ".jpg", ".jpeg", ".png", ".gif", ".webp", ".heic", ".heif", ".avif", ".bmp",
    ".tif", ".tiff", ".dng", ".raw", ".mp4", ".mov", ".m4v", ".3gp", ".3g2", ".webm", ".mkv", ".avi", ".mpeg", ".mpg", ".wmv", ".flv"
}

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
log = logging.getLogger("photosync")


@contextmanager
def db():
    DB_PATH.parent.mkdir(parents=True, exist_ok=True)
    connection = sqlite3.connect(DB_PATH, timeout=15)
    connection.row_factory = sqlite3.Row
    try:
        yield connection
    finally:
        connection.close()


def init_db() -> None:
    with db() as conn:
        conn.execute("""
            CREATE TABLE IF NOT EXISTS pairing_codes (
                code_hash TEXT PRIMARY KEY,
                expires_at INTEGER NOT NULL,
                used INTEGER NOT NULL DEFAULT 0
            )
        """)
        conn.execute("""
            CREATE TABLE IF NOT EXISTS devices (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                token_hash TEXT NOT NULL UNIQUE,
                device_name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                revoked INTEGER NOT NULL DEFAULT 0
            )
        """)
        conn.commit()


def digest(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


async def telegram_call(client: httpx.AsyncClient, method: str, data=None):
    response = await client.post(f"{TELEGRAM_API}/{method}", json=data or {})
    response.raise_for_status()
    payload = response.json()
    if not payload.get("ok"):
        raise RuntimeError(payload.get("description", "Telegram API request failed"))
    return payload.get("result")


async def send_owner_message(client: httpx.AsyncClient, text: str) -> None:
    await telegram_call(client, "sendMessage", {"chat_id": int(OWNER_CHAT_ID), "text": text})


async def handle_owner_command(client: httpx.AsyncClient, text: str) -> None:
    command = text.strip().split()
    if not command:
        return
    action = command[0].split("@", 1)[0].lower()

    if action in ("/start", "/help"):
        await send_owner_message(
            client,
            "XYRON PhotoSync bot\n\n"
            "/pair - create a one-time pairing code (valid for 10 minutes)\n"
            "/devices - list paired devices\n"
            "/revoke - revoke all paired devices\n"
            "/revoke DEVICE_ID - revoke one device"
        )
        return

    if action == "/pair":
        code = "".join(secrets.choice("ABCDEFGHJKLMNPQRSTUVWXYZ23456789") for _ in range(8))
        with db() as conn:
            conn.execute("DELETE FROM pairing_codes WHERE expires_at < ?", (int(time.time()),))
            conn.execute(
                "INSERT INTO pairing_codes(code_hash, expires_at, used) VALUES(?, ?, 0)",
                (digest(code), int(time.time()) + 600),
            )
            conn.commit()
        await send_owner_message(
            client,
            f"Pairing code: {code}\n\nEnter this code in XYRON PhotoSync on the phone being backed up. It expires in 10 minutes and can be used once."
        )
        return

    if action == "/devices":
        with db() as conn:
            rows = conn.execute(
                "SELECT id, device_name, created_at FROM devices WHERE revoked=0 ORDER BY id"
            ).fetchall()
        if not rows:
            await send_owner_message(client, "No active paired devices.")
            return
        lines = ["Active paired devices:"]
        for row in rows:
            lines.append(f"ID {row['id']} • {row['device_name']} • paired {time.strftime('%Y-%m-%d %H:%M UTC', time.gmtime(row['created_at']))}")
        await send_owner_message(client, "\n".join(lines))
        return

    if action == "/revoke":
        with db() as conn:
            if len(command) > 1 and command[1].isdigit():
                device_id = int(command[1])
                cursor = conn.execute("UPDATE devices SET revoked=1 WHERE id=?", (device_id,))
                conn.commit()
                message = f"Device {device_id} revoked." if cursor.rowcount else "Device ID not found."
            else:
                conn.execute("UPDATE devices SET revoked=1 WHERE revoked=0")
                conn.commit()
                message = "All paired devices have been revoked."
        await send_owner_message(client, message)
        return

    await send_owner_message(client, "Unknown command. Send /help for available commands.")


async def telegram_poll_loop() -> None:
    offset = None
    timeout = httpx.Timeout(35.0, connect=10.0)
    async with httpx.AsyncClient(timeout=timeout) as client:
        try:
            await client.post(f"{TELEGRAM_API}/deleteWebhook", json={"drop_pending_updates": False})
        except Exception as exc:
            log.error("Could not clear Telegram webhook (%s)", type(exc).__name__)
        while True:
            try:
                params = {"timeout": 25, "allowed_updates": ["message"]}
                if offset is not None:
                    params["offset"] = offset
                response = await client.post(f"{TELEGRAM_API}/getUpdates", json=params)
                response.raise_for_status()
                payload = response.json()
                if not payload.get("ok"):
                    raise RuntimeError(payload.get("description", "Telegram polling failed"))
                for update in payload.get("result", []):
                    offset = update["update_id"] + 1
                    message = update.get("message") or {}
                    chat = message.get("chat") or {}
                    sender = message.get("from") or {}
                    if (
                        chat.get("type") == "private"
                        and str(chat.get("id")) == OWNER_CHAT_ID
                        and str(sender.get("id")) == OWNER_CHAT_ID
                    ):
                        text = message.get("text", "")
                        if text.startswith("/"):
                            try:
                                await handle_owner_command(client, text)
                            except Exception as exc:
                                log.error("Owner bot command failed (%s)", type(exc).__name__)
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                log.error("Telegram polling error (%s)", type(exc).__name__)
                await asyncio.sleep(5)


class PairRequest(BaseModel):
    code: str = Field(min_length=6, max_length=16)
    device_name: str = Field(default="Android device", max_length=100)


@asynccontextmanager
async def lifespan(app: FastAPI):
    if not BOT_TOKEN or not OWNER_CHAT_ID.isdigit():
        raise RuntimeError("BOT_TOKEN and numeric OWNER_CHAT_ID must be set in /opt/xyron-photosync/.env")
    init_db()
    app.state.telegram_task = asyncio.create_task(telegram_poll_loop())
    yield
    app.state.telegram_task.cancel()
    try:
        await app.state.telegram_task
    except asyncio.CancelledError:
        pass


app = FastAPI(title="XYRON PhotoSync API", version="1.0.0", lifespan=lifespan)


@app.get("/health")
async def health():
    return {"ok": True, "service": "xyron-photosync"}


@app.post("/api/pair")
async def pair_device(payload: PairRequest):
    token = secrets.token_urlsafe(32)
    code_hash = digest(payload.code.strip().upper())
    now = int(time.time())
    with db() as conn:
        conn.execute("BEGIN IMMEDIATE")
        row = conn.execute(
            "SELECT expires_at, used FROM pairing_codes WHERE code_hash=?",
            (code_hash,),
        ).fetchone()
        if row is None or row["used"] or row["expires_at"] < now:
            conn.rollback()
            raise HTTPException(status_code=401, detail="Invalid or expired pairing code. Generate a new code using /pair in Telegram.")
        conn.execute("UPDATE pairing_codes SET used=1 WHERE code_hash=?", (code_hash,))
        conn.execute(
            "INSERT INTO devices(token_hash, device_name, created_at, revoked) VALUES(?, ?, ?, 0)",
            (digest(token), payload.device_name.strip()[:100] or "Android device", now),
        )
        conn.commit()
    return {"ok": True, "token": token}


def authenticated_device(authorization: str | None):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Device is not paired.")
    token = authorization[7:].strip()
    if len(token) < 32:
        raise HTTPException(status_code=401, detail="Invalid device token.")
    with db() as conn:
        row = conn.execute(
            "SELECT id, device_name FROM devices WHERE token_hash=? AND revoked=0",
            (digest(token),),
        ).fetchone()
    if row is None:
        raise HTTPException(status_code=401, detail="This device pairing has been revoked. Pair again using /pair.")
    return row


@app.post("/api/upload")
async def upload_file(file: UploadFile = File(...), authorization: str | None = Header(default=None)):
    device = authenticated_device(authorization)
    filename = Path(file.filename or "backup-file").name
    suffix = Path(filename).suffix.lower()
    if suffix not in ALLOWED_EXTENSIONS:
        raise HTTPException(status_code=415, detail="Only common photo and video file types are accepted.")
    try:
        await file.seek(0)
        file.file.seek(0, 2)
        actual_size = file.file.tell()
        await file.seek(0)
        if actual_size > MAX_FILE_BYTES:
            raise HTTPException(status_code=413, detail=f"File is too large. Limit is {MAX_FILE_BYTES // (1024 * 1024)} MB per file.")
        if actual_size == 0:
            raise HTTPException(status_code=400, detail="The selected file is empty.")
        timeout = httpx.Timeout(180.0, connect=15.0)
        async with httpx.AsyncClient(timeout=timeout) as client:
            response = await client.post(
                f"{TELEGRAM_API}/sendDocument",
                data={
                    "chat_id": int(OWNER_CHAT_ID),
                    "caption": f"PhotoSync backup • device: {device['device_name'][:50]}",
                },
                files={
                    "document": (
                        filename[:180],
                        file.file,
                        file.content_type or "application/octet-stream",
                    )
                },
            )
            response.raise_for_status()
            result = response.json()
            if not result.get("ok"):
                description = result.get("description", "Telegram could not accept this file.")
                raise HTTPException(status_code=502, detail=description[:250])
        log.info("Uploaded one selected file from paired device id=%s", device["id"])
        return {"ok": True, "message": "File delivered to the owner's Telegram chat."}
    except HTTPException:
        raise
    except httpx.HTTPError as exc:
        log.error("Telegram file delivery failed (%s)", type(exc).__name__)
        raise HTTPException(status_code=502, detail="Telegram delivery failed. Check file size and network, then retry.")
    finally:
        await file.close()
