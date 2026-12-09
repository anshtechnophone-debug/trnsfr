# XYRON PhotoSync

A transparent Android prototype for reviewing device media access and optional location access.

## Current prototype

- White, minimal Android screen with a **Gallery** action.
- Requests Android media permissions and counts accessible photos and videos.
- Separately requests location permission and displays location updates while the app is in the foreground.
- Shows a clear notice that media and location are **not uploaded** by this prototype.
- Does not contain a Telegram bot token, remote collection endpoint, or hidden background tracker.

## Build APK

The GitHub Actions workflow at `.github/workflows/android.yml` builds a debug APK on pushes to `main` and on manual workflow dispatch.

After a successful run:
1. Open the repository's **Actions** tab.
2. Open the **Build Android APK** run.
3. Under **Artifacts**, download `XYRON-PhotoSync-debug-apk`.
4. Extract the ZIP to get `app-debug.apk`.

## Before any remote transfer

A later release needs a secure backend, one-time device pairing, authenticated upload endpoints, explicit transfer controls, and a clear destination display. Location updates must remain visible and user-controllable. Do not put bot credentials in the APK.

This repository currently builds a local-only prototype; it does not yet send data to Telegram.
