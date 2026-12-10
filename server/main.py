import os
import tempfile
from pathlib import Path

import httpx
from fastapi import FastAPI, File, Form, HTTPException, UploadFile, Request

BOT_TOKEN = os.environ["BOT_TOKEN"]
OWNER_CHAT_ID = os.environ["OWNER_CHAT_ID"]
MAX_FILE_BYTES = 49 * 1024 * 1024

app = FastAPI(title="XYRON Data Transfer API")


@app.get("/health")
async def health():
    return {"ok": True}


@app.post("/v1/upload")
async def upload_media(request: Request, category: str = Form(...), file: UploadFile = File(...)):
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

        caption = f"XYRON Data Transfer\\nCategory: {category}\\nFile: {file.filename or 'media'}"
        telegram_url = f"https://api.telegram.org/bot{BOT_TOKEN}/sendDocument"
        with open(temp_path, "rb") as stream:
            async with httpx.AsyncClient(timeout=180) as client:
                response = await client.post(
                    telegram_url,
                    data={"chat_id": OWNER_CHAT_ID, "caption": caption},
                    files={"document": (file.filename or "media.bin", stream,
                                        file.content_type or "application/octet-stream")},
                )
        result = response.json()
        if not response.is_success or not result.get("ok"):
            raise HTTPException(status_code=502, detail="Telegram delivery failed: " +
                                result.get("description", "unknown error"))
        return {"ok": True, "file_name": file.filename, "category": category}
    finally:
        await file.close()
        if temp_path and os.path.exists(temp_path):
            os.unlink(temp_path)
