import os
from contextlib import asynccontextmanager

import httpx
from fastapi import FastAPI, File, Form, HTTPException, UploadFile

BOT_TOKEN = os.environ["BOT_TOKEN"]
OWNER_CHAT_ID = os.environ["OWNER_CHAT_ID"]
MAX_FILE_BYTES = 49 * 1024 * 1024

TELEGRAM_URL = f"https://api.telegram.org/bot{BOT_TOKEN}/sendDocument"


@asynccontextmanager
async def lifespan(app: FastAPI):
    # Reuse connections across uploads instead of creating a new client per file.
    async with httpx.AsyncClient(
        timeout=httpx.Timeout(180.0, connect=20.0),
        limits=httpx.Limits(max_keepalive_connections=10, max_connections=10),
    ) as client:
        app.state.telegram_client = client
        yield


app = FastAPI(title="XYRON Data Transfer API", lifespan=lifespan)


@app.get("/health")
async def health():
    return {"ok": True}


@app.post("/v1/upload")
async def upload_media(category: str = Form(...), file: UploadFile = File(...)):
    allowed = {"camera_photos", "camera_videos", "screenshots", "other_photos", "other_videos"}
    if category not in allowed:
        raise HTTPException(status_code=400, detail="Unknown media category")

    try:
        total = 0
        while chunk := await file.read(1024 * 1024):
            total += len(chunk)
            if total > MAX_FILE_BYTES:
                raise HTTPException(status_code=413, detail="File exceeds 49 MiB limit")
        if total == 0:
            raise HTTPException(status_code=400, detail="Empty file")

        await file.seek(0)
        caption = f"XYRON Data Transfer\nCategory: {category}\nFile: {file.filename or 'media'}"
        response = await app.state.telegram_client.post(
            TELEGRAM_URL,
            data={"chat_id": OWNER_CHAT_ID, "caption": caption},
            files={"document": (
                file.filename or "media.bin",
                file.file,
                file.content_type or "application/octet-stream",
            )},
        )
        result = response.json()
        if not response.is_success or not result.get("ok"):
            raise HTTPException(
                status_code=502,
                detail="Telegram delivery failed: " + result.get("description", "unknown error"),
            )
        return {"ok": True, "file_name": file.filename, "category": category}
    except HTTPException:
        raise
    except (httpx.HTTPError, ValueError) as exc:
        raise HTTPException(status_code=502, detail=f"Telegram upload request failed: {exc}") from exc
    finally:
        await file.close()
