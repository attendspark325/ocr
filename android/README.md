# Scriptum AI: native Android app

A native Android client (Kotlin, Jetpack Compose, Material 3) for the Scriptum AI OCR and Document Intelligence backend.

## What is in this folder

| Path | Contents |
|---|---|
| `android/` | Complete Android Studio project (open this folder in Android Studio) |
| `backend/` | The existing Node/Express backend with the bug fixes and the new auth API the app needs |
| `apk/` | Built and signature-verified APKs |
| `aab/` | Signed release Android App Bundle |
| `SHA256SUMS.txt` | Checksums of every delivered APK/AAB |

## Important: the backend is Node, not Python

The spec mentions a Python FastAPI backend. The real backend in this project is **TypeScript/Express** (`server.ts`) that calls Gemini. The app talks to that backend's REST API (`/api/v1/...`). No Python service exists, and none was invented.

## Toolchain (verified working on 2026-12-18)

- Android Gradle Plugin 9.5.3 (built-in Kotlin), Gradle 9.9.4 wrapper, JDK 21
- Kotlin 2.4.21. Kotlin 2.5.0 is out, but Hilt 2.61 cannot read 2.5 metadata yet. Bump Kotlin once Hilt supports it.
- compileSdk 37.1, targetSdk 36, minSdk 26 (Android 8.0)
- Compose BOM 2026.12.00, Material 3 1.5, Navigation 2.10 (type-safe routes), Hilt 2.61 + KSP 2.3.16
- Room 2.8.5 encrypted with SQLCipher 4.22, WorkManager 2.12, CameraX 1.7, Retrofit 3 + OkHttp 5 (SSE), Firebase Auth/Realtime Database, Coil 3
- OpenCV 4.14 (edge detection, perspective warp, enhancement), ML Kit Text Recognition (Latin + Devanagari, bundled) and Language ID

## Build

```bash
cd android
# Android SDK path goes in local.properties (sdk.dir=...) or ANDROID_HOME
./gradlew assembleDevDebug          # debug APK, points at http://10.0.2.2:3000 (emulator -> host)
./gradlew assembleProdRelease       # signed, R8-minified release APKs (per-ABI + universal)
./gradlew bundleProdRelease         # signed release AAB for Google Play
./gradlew lintProdRelease testDevDebugUnitTest
```

On a machine with under 8 GB RAM add `--max-workers=2`.

Run `assembleProdRelease` and `bundleProdRelease` as **separate** Gradle invocations. AGP 9 cannot shrink resources for ABI-split APKs and a bundle in one build, so splits are switched off automatically for bundle tasks.

### Build variants

| Variant | applicationId | Default server | Cleartext HTTP |
|---|---|---|---|
| devDebug | `ai.scriptum.ocr.dev.debug` | `http://10.0.2.2:3000/` | allowed (local testing) |
| prodDebug | `ai.scriptum.ocr.debug` | `https://api.scriptum.example/` | blocked |
| prodRelease | `ai.scriptum.ocr` | `https://api.scriptum.example/` | blocked |

`api.scriptum.example` is a placeholder. Change `DEFAULT_API_BASE_URL` in `app/build.gradle.kts` to your real HTTPS server. Users can also set the server URL on the sign-in screen ("Server" field, with a connection test), so no rebuild is needed to point at a different server.

### Release signing

No credentials are hard-coded. Signing is read from `android/keystore.properties` (git-ignored) or from environment variables:

```properties
storeFile=/absolute/path/scriptum-release.jks
storePassword=...
keyAlias=scriptum
keyPassword=...
```

Environment variable equivalents: `SCRIPTUM_KEYSTORE_FILE`, `SCRIPTUM_KEYSTORE_PASSWORD`, `SCRIPTUM_KEY_ALIAS`, `SCRIPTUM_KEY_PASSWORD`.

The delivered release APK/AAB were signed with a throwaway RSA-4096 key generated in the build container. That key is **not** included in this delivery. For Play Store publishing, create your own upload key:

```bash
keytool -genkeypair -v -keystore scriptum-release.jks -alias scriptum -keyalg RSA -keysize 4096 -validity 10000
```

Then rebuild. Because of the key change, a release APK from this delivery cannot be updated in place by one you sign yourself. Uninstall it first.

## Run the backend

```bash
cd backend
npm install
npm run ocr:setup                # downloads and checks the local OCR models (about 300 MB, once)
export GEMINI_API_KEY=...        # optional for OCR; required for handwriting and exam evaluation
export GEMINI_MODEL=...          # optional, overrides the model name
export REQUIRE_AUTH=true         # default; the Android app signs in with a token
export ENABLE_GUEST_ACCESS=true # opt in to anonymous guest accounts
npm run dev                      # http://0.0.0.0:3000
```

- **First account registered becomes admin.** Later accounts are `member`. An admin promotes teachers with `PATCH /api/v1/users/:userId/role` (body `{"role":"teacher"}`). There is no role-management screen in the app yet.
- Guest access is disabled unless `ENABLE_GUEST_ACCESS=true`. Guest data is private to each guest (see Guest mode below).
- `REQUIRE_AUTH=false` keeps the old browser UI usable (it has no sign-in screen). Role checks such as teacher approval and admin-only billing **stay enforced** even then, so mark approval from the old web UI no longer works without a teacher token. This is deliberate.
- Set `TRUST_PROXY=true` only when running behind a reverse proxy.

## OCR engine

The server has two OCR engines and manages both.

| Engine | Runs | Reads |
|---|---|---|
| Server engine | On your server, with PaddleOCR PP-OCRv6 and PP-OCRv5 models | Printed text in Latin, Chinese, Japanese, Hindi/Devanagari, Telugu, Tamil, Arabic, Korean and Cyrillic scripts, plus tables, headings and formulas |
| Cloud engine | Google Gemini, needs `GEMINI_API_KEY` | The same, plus handwriting, other scripts and exam evaluation |

**Modes** (Settings → OCR engine in the app, admins only):

- `auto` (default): uses Gemini when it is set up and healthy. If a call fails, the server engine reads the document and the summary says so. Without a key, the server engine does everything.
- `cloud`: Gemini only. Errors are shown, never hidden.
- `local`: nothing leaves your server. Handwriting and exam evaluation are not available.

**Live text.** In the camera, tap **Live text**. The phone reads Latin and Devanagari itself, offline. Telugu, Tamil, Arabic, Korean and Cyrillic frames go to the server engine, never to Gemini. Frames are not stored and use no page quota.

**What keeps it running**

- OCR runs in two separate processes, one for live frames and one for documents, so a long PDF does not freeze the camera view. A crashed or stuck process is replaced on the next request.
- Gemini calls time out after 2 minutes and are retried twice. After 3 failed requests in a row, Gemini is paused for 1 minute (5 minutes for a bad key), and `auto` uses the server engine meanwhile.
- Models are pinned to one revision and checked by SHA-256 when downloaded.
- Documents that were being read when the server stopped are marked as failed after a restart, instead of staying "in progress" forever.

**API**

| Request | Who | What |
|---|---|---|
| `GET /api/v1/ocr/engine` | Signed in | Status, download progress, timings and failures |
| `PATCH /api/v1/ocr/engine` | Admin | `{"mode":"auto\|cloud\|local","quality":"balanced\|max","liveEnabled":true}` |
| `POST /api/v1/ocr/engine/prepare` | Admin | Downloads and loads the models now |
| `POST /api/v1/ocr/live` | Signed in | One JPEG/PNG/WebP `frame` (4 MB at most) and optional `languageHints`. Limits per minute: 180 frames, or 60 for guests |

`GET /api/v1/jobs/:id/stream` now also sends each page's text as soon as it is read.

**Settings by environment variable:** `OCR_MODEL_DIR` (default `.data/models`), `OCR_MODEL_BASE_URL` (your own mirror of the model files), `OCR_PRELOAD=false` (do not download and load models at startup), `OCR_MAX_PDF_PAGES` (default 300).

**Measured** on 4 CPU cores without a GPU, on generated test pages made to look like photos (perspective, shadow, blur), not on real camera photos:

- Wrong characters per page, not counting spacing: 0% to 2.6% across English, Hindi, Telugu, Tamil, Arabic, Korean, Russian and a mixed page, including English and Telugu pages tilted by 8° or 15°, sideways and upside down. Clean Japanese and Chinese pages read without errors.
- `max` quality took about twice as long and was no better on most of these pages, so `balanced` is the default.
- Live frame on the server: about 0.5 to 0.7 seconds with the script chosen.
- Document page: about 2 to 5 seconds. A dense full page of small text takes 12 to 17 seconds.
- Memory: about 3.5 GB once every model is loaded and about 5 GB after use, so plan for 8 GB of RAM.

Tests: `npm test` (seconds, no models needed) and `npm run test:ocr` (about a minute, needs `npm run ocr:setup` first).

## Guest mode

Tap **Continue as guest** on the sign-in screen to use the app without an account. This is a real server-side session, not a local demo:

- The server creates a temporary `guest` account with a 7-day token. No email or password is needed. `POST /api/v1/auth/guest` is rate-limited to 5 per hour per IP.
- Guests can scan, run server OCR, edit text and export. They get `GUEST_PAGE_LIMIT` pages (default 10, set by env var). Every page also counts toward the workspace quota.
- Guest documents and exports are private. Other users can't see or open them, and guests can't see anyone else's. The server returns 404 for those, not just a hidden UI.
- Library, School exams, workspace settings, users and API keys are blocked for guests on the server (403 `GUEST_RESTRICTED`). The app hides them too.
- **Create account** (`POST /api/v1/auth/guest/upgrade`) turns the guest into a normal member. All of their documents are kept.
- **End guest session** (sign out) permanently deletes the guest account, documents, exports and uploaded images on the server, and wipes the app's local cache. Guests that are never upgraded are deleted automatically once their 7-day session expires.
- Guest access is **off** unless the server is started with `ENABLE_GUEST_ACCESS=true`.

## Firebase guest presence

The Android sign-in screen offers **Continue as guest**. Firebase Anonymous Authentication supplies a guest identity and Realtime Database tracks that guest at `presence/{uid}` (online/offline and last-changed timestamp). The app's documents and other workspace records continue to use the Scriptum backend; OCR job progress continues to use its existing SSE stream.

Before trying guest sign-in:

1. Enable **Authentication → Sign-in method → Anonymous** in the Firebase project.
2. Create/enable the Realtime Database at the configured URL and paste [database.rules.json](../database.rules.json) into its Rules tab.
3. Register the Android package `ai.scriptum.ocr` in Firebase for production. The supplied `FIREBASE_APP_ID` is the Web app ID; build with the Android app ID using `-PfirebaseAppId=1:...:android:...`.
4. Start the backend with `ENABLE_GUEST_ACCESS=true` (see Guest mode above).

The Firebase client API key is an app identifier, not a server credential. Database access is governed by Firebase Rules; never put service-account credentials in the Android app.

## Screens (all 24)

Splash, Onboarding, Sign in / Register, Dashboard, Camera scanner, Gallery & file import (Photo Picker + document picker), Multi-page scan review, Image preprocessing (crop corners, rotate, filters), Language selection & detection, OCR processing (live server status via SSE), Text editor, Handwriting view, Document preview (with recognised-region overlay), Library, Exams workspace, Answer-sheet review, Marks verification, Export Studio (live preview), Export preview (PdfRenderer), Downloads, History, Subscription & usage, Profile, Settings.

Layouts switch to a navigation rail on tablets and other wide windows. Light and dark themes use a blue accent.

## What works offline vs online

| Feature | Offline | Notes |
|---|---|---|
| Camera scanning, edge detection, auto-capture, perspective correction, crop, rotate, enhancement | Yes | OpenCV on device |
| Multi-page PDF creation from scans | Yes | Android PdfDocument |
| On-device OCR, Latin and Devanagari scripts, also live in the camera | Yes | ML Kit bundled models, labelled "On-device" in the app |
| Live text in other scripts | **No** | Read by the server engine |
| On-device language identification | Yes | ML Kit Language ID |
| Saved documents, history, library cache, text edits | Yes | Encrypted Room DB. Edits sync when back online |
| Upload queue | Yes (queued) | Uploads run via WorkManager when a network is available, with retry/backoff |
| Server OCR: tables, math, layout, other scripts, batch | **No** | Needs the backend. Handwriting also needs Gemini |
| Exam evaluation, teacher approval, marksheet export | **No** | Server-side, role-checked |
| Export to PDF/DOCX/XLSX/PPTX/CSV/TXT | **No** | Generated by the backend. The Export Studio preview itself renders locally |
| Sign in / register / guest session | **No** | Needs the backend. Guest presence also uses Firebase |

The app never shows made-up OCR text. Server results show the backend's real job stage and progress. On-device results are clearly labelled and are not mixed with server results.

## Security

- Auth token, user profile and the database passphrase are encrypted with an AES-256-GCM key held in Android Keystore.
- Local database is SQLCipher-encrypted. Backups and device transfer exclude app data.
- Release builds are HTTPS-only (network security config). Cleartext is allowed only in the `dev` flavor.
- R8 minification and resource shrinking are on for release builds.
- A 401 from the server clears the session and returns to sign-in.
- Guest Firebase access uses anonymous Authentication and owner-scoped Realtime Database writes. Crash reporting still writes logs locally (Settings → "Crash reports", shareable).

## School marks rules (enforced on the server, not only in the UI)

- Only `teacher` or `admin` can create exams, evaluate sheets, edit marks and approve.
- AI marks are **provisional** until a teacher approves the sheet. Approved sheets are locked (HTTP 409) until a teacher re-opens them.
- Approval is refused while student identity verification is pending (low-confidence or missing name/roll number).
- `maxMarks` always comes from the teacher's rubric, never from the AI. Unanswered questions get 0 with a "verify manually" note.
- Marksheet CSV export can be limited to approved sheets. Provisional rows are labelled, and spreadsheet formula injection is escaped.

## Backend bugs fixed

1. No authentication at all: anyone could approve marks, change plans or create API keys. Added accounts, hashed passwords (scrypt), expiring tokens, role checks and login rate limiting.
2. Mark approval accepted any actor name and any marks. Approval is now tied to the signed-in teacher, marks are validated, and totals and grade are recomputed.
3. Fabricated OCR confidence: missing values defaulted to 92% confidence, quality 88 and "English". They now show 0 / "Unknown".
4. Exam `maxMarks` was taken from the AI response. It now always comes from the rubric.
5. Quota bypass: batch OCR and exam evaluation did not check the page quota.
6. Multi-page uploads counted as one page.
7. Status stream (SSE) never closed and leaked connections for unknown or finished jobs.
8. Non-ASCII filenames (Hindi, etc.) were garbled by multer's latin1 decoding.
9. DOCX export lost all line breaks.
10. Export settings were not validated, which allowed CSS/OOXML injection through colors and fonts. Font weight was ignored.
11. The data file could be corrupted by a crash mid-write. Writes are now atomic, and a corrupt file is backed up instead of being silently wiped.
12. Deleting a document did not cancel its running job.
13. Unknown `/api` routes returned the HTML page instead of a JSON 404. Upload size errors returned 500 instead of 413.
14. `npm install` failed with an ERESOLVE conflict (esbuild vs vite 8).

## Known limitations (honest list)

- **Not tested on a physical device or emulator.** The build container has no Android device and no KVM for an emulator. The APKs/AAB were built, signed and verified with `apksigner`, `aapt2` and `jarsigner`, but camera, gallery, OCR calls, downloads and layouts have not been exercised at runtime. Please install `apk/scriptum-debug-arm64-v8a.apk` (with the backend on your PC) and report anything that misbehaves.
- PDF export from the backend uses standard PDF fonts, so non-Latin scripts (Hindi, Arabic, CJK) come out as "?". Use DOCX for those until a Unicode font is embedded server-side.
- No payment gateway: the Subscription screen shows real usage and plan limits, and plan changes are admin-only. Billing (Razorpay/Stripe/Play Billing) is not implemented.
- Library "cloud sync" means sync with your own backend server, not a third-party cloud.
- On-device OCR covers Latin and Devanagari only. Other scripts and handwriting need the server.
- The universal release APK is large (~149 MB) because OpenCV and ML Kit ship native code for three CPU types. Use the per-ABI APK (arm64-v8a is ~46 MB, right for almost every modern phone) or the AAB, which Play splits per device.

## Delivered files

| File | Use |
|---|---|
| `apk/scriptum-debug-arm64-v8a.apk` | Debug build for real phones. Talks to `http://10.0.2.2:3000` by default; on a real phone set the Server field on sign-in to your PC's LAN address, e.g. `http://192.168.1.20:3000` |
| `apk/scriptum-debug-universal.apk` | Debug build for any CPU, including the x86_64 emulator |
| `apk/scriptum-release-arm64-v8a.apk` | Signed release, modern phones (recommended) |
| `apk/scriptum-release-armeabi-v7a.apk` | Signed release, older 32-bit phones |
| `apk/scriptum-release-universal.apk` | Signed release, any CPU |
| `aab/scriptum-release.aab` | Signed release bundle for Google Play |

Install with `adb install -r apk/scriptum-debug-arm64-v8a.apk`, or copy the APK to the phone and open it (allow "Install unknown apps").
