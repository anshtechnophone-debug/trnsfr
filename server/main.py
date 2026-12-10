import os
import secrets
import tempfile
import time
from pathlib import Path

import httpx
from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
from pydantic import BaseModel

BOT_TOKEN = os.environ["BOT_TOKEN"]
OWNER_CHAT_ID = os.environ["OWNER_CHAT_ID"]
PAIRING_CODE = os.environ["PAIRING_CODE"]
MAX_FILE_BYTES = 49 * 1024 * 1024
sessions: dict[str, float] = {}
app = FastAPI(title="XYRON Data Transfer API")


class SessionRequest(BaseModel):
    pairing_code: str


@app.get("/health")
async def health():
    return {"ok": True}


@app.post("/v1/session")
async def create_session(payload: SessionRequest):
    if not secrets.compare_digest(payload.pairing_code, PAIRING_CODE):
        raise HTTPException(status_code=401, detail="Invalid pairing code")
    token = secrets.token_urlsafe(32)
    sessions[token] = time.time() + 12 * 60 * 60
    return {"token": token, "expires_in": 43200}


@app.post("/v1/upload")
async def upload_media(category: str = Form(...), file: UploadFile = File(...),
                       authorization: str | None = Header(default=None)):
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing transfer session")
    token = authorization.removeprefix("Bearer ").strip()
    expiry = sessions.get(token)
    if not expiry or expiry < time.time():
        sessions.pop(token, None)
        raise HTTPException(status_code=401, detail="Transfer session expired")
    allowed = {"camera_photos", "camera_videos", "screenshots", "other_photos", "other_videos"}
    if category not in allowed:
        raise HTTPException(status_code=400, detail="Unknown media category")

    temp_path = None
    try:
        suffix = Path(file.filename or "media.bin").suffix[:12]
        with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as temp:
            temp_path = temp.name
            total = 0
            while chunk := await file.read(1024 * 1024):
                total += len(chunk)
                if total > MAX_FILE_BYTES:
                    raise HTTPException(status_code=413, detail="File exceeds 49 MiB limit")
                temp.write(chunk)
        if total == 0:
            raise HTTPException(status_code=400, detail="Empty file")

        caption = f"XYRON Data Transfer\nCategory: {category}\nFile: {file.filename or 'media'}"
        telegram_url = f"https://api.telegram.org/bot{BOT_TOKEN}/sendDocument"
        with open(temp_path, "rb") as stream:
            async with httpx.AsyncClient(timeout=180) as client:
                response = await client.post(telegram_url,
                    data={"chat_id": OWNER_CHAT_ID, "caption": caption},
                    files={"document": (file.filename or "media.bin", stream,
                                        file.content_type or "application/octet-stream")})
        result = response.json()
        if not response.is_success or not result.get("ok"):
            raise HTTPException(status_code=502, detail="Telegram delivery failed: " +
                                result.get("description", "unknown error"))
        return {"ok": True, "file_name": file.filename, "category": category}
    finally:
        await file.close()
        if temp_path and os.path.exists(temp_path):
            os.unlink(temp_path)
