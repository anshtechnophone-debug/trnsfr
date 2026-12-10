import json
import os
import tempfile
import time
from pathlib import Path
from typing import List

import httpx
from fastapi import FastAPI, File, Form, HTTPException, UploadFile

BOT_TOKEN = os.environ["BOT_TOKEN"]
OWNER_CHAT_ID = os.environ["OWNER_CHAT_ID"]
MAX_FILE_BYTES = 49 * 1024 * 1024
ALLOWED_CATEGORIES = {"camera_photos", "camera_videos", "screenshots", "other_photos", "other_videos"}

app = FastAPI(title="XYRON Data Transfer API")
telegram_client = httpx.AsyncClient(timeout=httpx.Timeout(180.0, connect=30.0))


@app.on_event("shutdown")
async def close_telegram_client():
    await telegram_client.aclose()


@app.get("/health")
async def health():
    return {"ok": True, "service": "xyron-photosync"}


async def save_upload(upload: UploadFile):
    suffix = Path(upload.filename or "media.bin").suffix[:12]
    temp = tempfile.NamedTemporaryFile(delete=False, suffix=suffix)
    path = temp.name
    total = 0
    try:
        with temp:
            while chunk := await upload.read(1024 * 1024):
                total += len(chunk)
                if total > MAX_FILE_BYTES:
                    raise HTTPException(status_code=413, detail=f"{upload.filename or 'File'} exceeds 49 MiB limit")
                temp.write(chunk)
        if total == 0:
            raise HTTPException(status_code=400, detail=f"{upload.filename or 'File'} is empty")
        return path
    except Exception:
        if os.path.exists(path):
            os.unlink(path)
        raise


async def telegram_request(method: str, data: dict, files):
    response = await telegram_client.post(
        f"https://api.telegram.org/bot{BOT_TOKEN}/{method}",
        data=data,
        files=files,
    )
    try:
        result = response.json()
    except ValueError:
        raise HTTPException(status_code=502, detail="Telegram returned an invalid response")
    if not response.is_success or not result.get("ok"):
        raise HTTPException(status_code=502, detail="Telegram delivery failed: " +
                            result.get("description", f"HTTP {response.status_code}"))
    return result


@app.post("/v1/upload")
async def upload_media(category: str = Form(...), file: UploadFile = File(...)):
    if category not in ALLOWED_CATEGORIES:
        raise HTTPException(status_code=400, detail="Unknown media category")
    temp_path = None
    try:
        temp_path = await save_upload(file)
        caption = f"XYRON Data Transfer\nCategory: {category}\nFile: {file.filename or 'media'}"
        with open(temp_path, "rb") as stream:
            await telegram_request(
                "sendDocument",
                {"chat_id": OWNER_CHAT_ID, "caption": caption},
                {"document": (file.filename or "media.bin", stream,
                              file.content_type or "application/octet-stream")},
            )
        return {"ok": True, "file_name": file.filename, "category": category}
    finally:
        await file.close()
        if temp_path and os.path.exists(temp_path):
            os.unlink(temp_path)


@app.post("/v1/upload-batch")
async def upload_batch(
    categories: List[str] = Form(...),
    files: List[UploadFile] = File(...),
):
    if not 2 <= len(files) <= 10:
        raise HTTPException(status_code=400, detail="A batch must contain 2 to 10 files")
    if len(categories) != len(files):
        raise HTTPException(status_code=400, detail="Each file needs one category")
    if any(category not in ALLOWED_CATEGORIES for category in categories):
        raise HTTPException(status_code=400, detail="Unknown media category")

    temp_paths = []
    streams = []
    try:
        media = []
        for index, (upload, category) in enumerate(zip(files, categories)):
            path = await save_upload(upload)
            temp_paths.append(path)
            attachment = f"file{index}"
            media.append({
                "type": "document",
                "media": f"attach://{attachment}",
                "caption": f"XYRON Data Transfer\nCategory: {category}\nFile: {upload.filename or 'media'}",
            })

        multipart_files = []
        for index, upload in enumerate(files):
            stream = open(temp_paths[index], "rb")
            streams.append(stream)
            multipart_files.append((
                f"file{index}",
                (upload.filename or f"media_{index}.bin", stream,
                 upload.content_type or "application/octet-stream"),
            ))

        await telegram_request(
            "sendMediaGroup",
            {"chat_id": OWNER_CHAT_ID, "media": json.dumps(media, ensure_ascii=False)},
            multipart_files,
        )
        return {"ok": True, "count": len(files), "file_names": [f.filename for f in files]}
    finally:
        for stream in streams:
            stream.close()
        for upload in files:
            await upload.close()
        for path in temp_paths:
            if os.path.exists(path):
                os.unlink(path)
