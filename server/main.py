import asyncio
import json
import os
import shutil
import sqlite3
import time
import uuid
from contextlib import asynccontextmanager, contextmanager, ExitStack
from pathlib import Path

import httpx
from fastapi import FastAPI, File, Form, HTTPException, UploadFile

BOT_TOKEN = os.environ["BOT_TOKEN"]
OWNER_CHAT_ID = os.environ["OWNER_CHAT_ID"]
DATA_DIR = Path(os.environ.get("PHOTOSYNC_DATA_DIR", "data")).resolve()
UPLOAD_DIR = DATA_DIR / "uploads"
DB_PATH = DATA_DIR / "photosync.sqlite3"
MAX_FILE_BYTES = 49 * 1024 * 1024
MAX_QUEUE_BYTES = int(os.environ.get("PHOTOSYNC_MAX_QUEUE_BYTES", str(1024 * 1024 * 1024)))
BATCH_SIZE = 10
BATCH_FLUSH_SECONDS = 2.0
MAX_DELIVERY_ATTEMPTS = 5
ALLOWED_CATEGORIES = {
    "camera_photos", "camera_videos", "screenshots", "other_photos", "other_videos"
}
TELEGRAM_API = f"https://api.telegram.org/bot{BOT_TOKEN}"


def connect_db():
    conn = sqlite3.connect(DB_PATH, timeout=30)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA busy_timeout=30000")
    return conn


@contextmanager
def db_connection():
    conn = connect_db()
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def init_db():
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    UPLOAD_DIR.mkdir(parents=True, exist_ok=True)
    with db_connection() as conn:
        conn.execute("PRAGMA journal_mode=WAL")
        conn.execute("""
            CREATE TABLE IF NOT EXISTS jobs (
                id TEXT PRIMARY KEY,
                file_id TEXT NOT NULL UNIQUE,
                session_id TEXT NOT NULL,
                filename TEXT NOT NULL,
                category TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                file_size INTEGER NOT NULL,
                file_path TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'queued',
                attempts INTEGER NOT NULL DEFAULT 0,
                created_at REAL NOT NULL,
                available_at REAL NOT NULL,
                sent_at REAL,
                last_error TEXT
            )
        """)
        conn.execute(
            "CREATE INDEX IF NOT EXISTS jobs_queue_idx "
            "ON jobs(status, available_at, created_at)"
        )
        conn.execute(
            "CREATE INDEX IF NOT EXISTS jobs_session_idx "
            "ON jobs(session_id, status, created_at)"
        )
        # A process restart must not strand jobs marked as in progress.
        conn.execute(
            "UPDATE jobs SET status='queued', available_at=? WHERE status='processing'",
            (time.time(),),
        )


def get_existing_job(file_id: str):
    with db_connection() as conn:
        row = conn.execute(
            "SELECT id, status FROM jobs WHERE file_id=?", (file_id,)
        ).fetchone()
        return dict(row) if row else None


def queued_bytes():
    with db_connection() as conn:
        row = conn.execute(
            "SELECT COALESCE(SUM(file_size), 0) AS total FROM jobs "
            "WHERE status IN ('queued', 'processing')"
        ).fetchone()
        return int(row["total"])


def copy_upload(source, destination: Path):
    total = 0
    with destination.open("wb") as output:
        while True:
            chunk = source.read(1024 * 1024)
            if not chunk:
                break
            total += len(chunk)
            if total > MAX_FILE_BYTES:
                raise HTTPException(status_code=413, detail="File exceeds 49 MiB limit")
            output.write(chunk)
    if total == 0:
        raise HTTPException(status_code=400, detail="Empty file")
    return total


def insert_job(job):
    with db_connection() as conn:
        conn.execute(
            """
            INSERT INTO jobs (
                id, file_id, session_id, filename, category, mime_type,
                file_size, file_path, status, created_at, available_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'queued', ?, ?)
            """,
            (
                job["id"], job["file_id"], job["session_id"], job["filename"],
                job["category"], job["mime_type"], job["file_size"],
                job["file_path"], job["created_at"], job["created_at"],
            ),
        )


def claim_photo_batch():
    now = time.time()
    with db_connection() as conn:
        first = conn.execute(
            """
            SELECT * FROM jobs
            WHERE status='queued' AND available_at <= ? AND mime_type LIKE 'image/%'
            ORDER BY created_at LIMIT 1
            """,
            (now,),
        ).fetchone()
        if not first:
            return None

        rows = conn.execute(
            """
            SELECT * FROM jobs
            WHERE status='queued' AND available_at <= ?
              AND mime_type LIKE 'image/%' AND session_id=?
            ORDER BY created_at LIMIT ?
            """,
            (now, first["session_id"], BATCH_SIZE),
        ).fetchall()

        if len(rows) < BATCH_SIZE and now - float(first["created_at"]) < BATCH_FLUSH_SECONDS:
            return None

        ids = [row["id"] for row in rows]
        conn.executemany(
            "UPDATE jobs SET status='processing' WHERE id=? AND status='queued'",
            [(job_id,) for job_id in ids],
        )
        return [dict(row) for row in rows]


def claim_video():
    now = time.time()
    with db_connection() as conn:
        row = conn.execute(
            """
            SELECT * FROM jobs
            WHERE status='queued' AND available_at <= ? AND mime_type LIKE 'video/%'
            ORDER BY created_at LIMIT 1
            """,
            (now,),
        ).fetchone()
        if not row or now - float(row["created_at"]) < BATCH_FLUSH_SECONDS:
            return None
        conn.execute(
            "UPDATE jobs SET status='processing' WHERE id=? AND status='queued'",
            (row["id"],),
        )
        return dict(row)


def mark_sent(jobs):
    now = time.time()
    with db_connection() as conn:
        conn.executemany(
            "UPDATE jobs SET status='sent', sent_at=?, last_error=NULL WHERE id=?",
            [(now, job["id"]) for job in jobs],
        )


def mark_failed_or_retry(jobs, error):
    with db_connection() as conn:
        for job in jobs:
            attempts = int(job["attempts"]) + 1
            status = "failed" if attempts >= MAX_DELIVERY_ATTEMPTS else "queued"
            available = time.time() + min(60, 2 ** attempts)
            conn.execute(
                """
                UPDATE jobs SET status=?, attempts=?, available_at=?, last_error=?
                WHERE id=?
                """,
                (status, attempts, available, str(error)[:1000], job["id"]),
            )


async def telegram_post(client, endpoint, *, data, files):
    response = await client.post(f"{TELEGRAM_API}/{endpoint}", data=data, files=files)
    try:
        payload = response.json()
    except ValueError:
        payload = {}
    if not response.is_success or not payload.get("ok"):
        description = payload.get("description") or response.text[:500] or "unknown Telegram error"
        raise RuntimeError(f"Telegram API error: {description}")
    return payload.get("result")


async def deliver_documents(client, jobs):
    with ExitStack() as stack:
        handles = []
        if len(jobs) == 1:
            job = jobs[0]
            handle = stack.enter_context(open(job["file_path"], "rb"))
            files = [("document", (job["filename"], handle, job["mime_type"]))]
            caption = f"XYRON PhotoSync\n{job['category']}\n{job['filename']}"
            await telegram_post(
                client, "sendDocument",
                data={"chat_id": OWNER_CHAT_ID, "caption": caption},
                files=files,
            )
            return

        media = []
        for index, job in enumerate(jobs):
            attach_name = f"file{index}"
            handle = stack.enter_context(open(job["file_path"], "rb"))
            handles.append(handle)
            item = {"type": "document", "media": f"attach://{attach_name}"}
            if index == 0:
                item["caption"] = f"XYRON PhotoSync · {len(jobs)} original photos"
            media.append(item)
        files = [
            (f"file{index}", (job["filename"], handles[index], job["mime_type"]))
            for index, job in enumerate(jobs)
        ]
        await telegram_post(
            client, "sendMediaGroup",
            data={"chat_id": OWNER_CHAT_ID, "media": json.dumps(media)},
            files=files,
        )


async def notify_progress(client, jobs):
    photos = len(jobs)
    noun = "photo" if photos == 1 else "photos"
    message = f"{photos} {noun} have been saved to Telegram."
    try:
        await telegram_post(
            client, "sendMessage",
            data={"chat_id": OWNER_CHAT_ID, "text": message},
            files=None,
        )
    except Exception:
        # Delivery is already confirmed; a progress-notification failure must not resend media.
        pass


async def delivery_worker(app):
    client = app.state.telegram_client
    while True:
        batch = await asyncio.to_thread(claim_photo_batch)
        is_photo_batch = batch is not None
        if batch is None:
            video = await asyncio.to_thread(claim_video)
            batch = [video] if video else None

        if not batch:
            await asyncio.sleep(0.35)
            continue

        try:
            await deliver_documents(client, batch)
            await asyncio.to_thread(mark_sent, batch)
            for job in batch:
                try:
                    Path(job["file_path"]).unlink(missing_ok=True)
                except OSError:
                    pass
            if is_photo_batch:
                await notify_progress(client, batch)
        except Exception as exc:
            await asyncio.to_thread(mark_failed_or_retry, batch, exc)


@asynccontextmanager
async def lifespan(app: FastAPI):
    init_db()
    async with httpx.AsyncClient(
        timeout=httpx.Timeout(180.0, connect=20.0),
        limits=httpx.Limits(max_keepalive_connections=12, max_connections=12),
    ) as client:
        app.state.telegram_client = client
        worker = asyncio.create_task(delivery_worker(app))
        try:
            yield
        finally:
            worker.cancel()
            try:
                await worker
            except asyncio.CancelledError:
                pass


app = FastAPI(title="XYRON PhotoSync API", lifespan=lifespan)


@app.get("/health")
async def health():
    return {"ok": True}


@app.post("/v1/upload")
async def upload_media(
    category: str = Form(...),
    file: UploadFile = File(...),
    file_id: str = Form(default=""),
    session_id: str = Form(default="legacy"),
):
    if category not in ALLOWED_CATEGORIES:
        raise HTTPException(status_code=400, detail="Unknown media category")

    file_id = file_id.strip() or uuid.uuid4().hex
    session_id = session_id.strip() or "legacy"
    if len(file_id) > 128 or len(session_id) > 128:
        raise HTTPException(status_code=400, detail="Invalid transfer identifiers")

    existing = await asyncio.to_thread(get_existing_job, file_id)
    if existing:
        return {"ok": True, "queued": True, "duplicate": True, "status": existing["status"]}

    if await asyncio.to_thread(queued_bytes) >= MAX_QUEUE_BYTES:
        raise HTTPException(status_code=503, detail="Transfer queue is full; retry shortly")

    destination = UPLOAD_DIR / f"{uuid.uuid4().hex}.upload"
    try:
        await file.seek(0)
        size = await asyncio.to_thread(copy_upload, file.file, destination)
        if await asyncio.to_thread(queued_bytes) + size > MAX_QUEUE_BYTES:
            raise HTTPException(status_code=503, detail="Transfer queue is full; retry shortly")

        mime_type = file.content_type or "application/octet-stream"
        if not (mime_type.startswith("image/") or mime_type.startswith("video/")):
            raise HTTPException(status_code=415, detail="Only image and video files are accepted")

        job = {
            "id": uuid.uuid4().hex,
            "file_id": file_id,
            "session_id": session_id,
            "filename": Path(file.filename or "media.bin").name[:240],
            "category": category,
            "mime_type": mime_type,
            "file_size": size,
            "file_path": str(destination),
            "created_at": time.time(),
        }
        try:
            await asyncio.to_thread(insert_job, job)
        except sqlite3.IntegrityError:
            destination.unlink(missing_ok=True)
            existing = await asyncio.to_thread(get_existing_job, file_id)
            if existing:
                return {"ok": True, "queued": True, "duplicate": True, "status": existing["status"]}
            raise
        return {"ok": True, "queued": True, "file_id": file_id, "size": size}
    except Exception:
        destination.unlink(missing_ok=True)
        raise
    finally:
        await file.close()
