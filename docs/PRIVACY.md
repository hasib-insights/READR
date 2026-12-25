# Privacy

READR is built offline-first. This page explains exactly what the app does and
does not do with your data.

## What READR does NOT do

- **No accounts or login.**
- **No advertising, no analytics, no tracking SDKs.**
- **No cloud sync of your documents.** Standard Android device backups may
  include app-private files; you can disable that in your device settings.

## The one network exception: updates (1.3.0+)

Since 1.3.0 READR requests the `INTERNET` permission for exactly one
purpose: the in-app updater.

- At launch it sends **one small request** to `api.github.com` asking for
  the latest release of the READR repository. No document data, no
  identifiers beyond ordinary HTTP, no third parties — just GitHub.
- When you tap **Update now**, it downloads the update APK from the release
  asset server and hands it to the system installer. Nothing is uploaded,
  ever: there is no upload, sync or telemetry code anywhere in the app.
- The check is silent and once per session; if you tap **Later**, the
  updater stays quiet until the app restarts.

## How your documents are handled

- Since 1.1.0, documents are opened **in place** through Android's Storage
  Access Framework: READR keeps the document's content URI and a read
  permission, and reads it directly. Your files are **never copied out of
  your storage** and never modified.
- PDFs are rendered straight from the content URI. EPUB, DOCX and TXT
  engines need random access, so while you read one, a transient working
  copy lives in the app's **cache** (`cache/sessions`) and is deleted the
  moment you close the document (leftovers are wiped at startup).
- You can revoke a document's access permission at any time from Android's
  file picker settings; removing a book from your shelf releases the
  permission too.

## What READR stores on your device

- **A local Room database** with library metadata: title, author, format,
  file size, added date, last opened date, reading progress and saved
  positions.
- **Generated cover images** inside `files/covers`.
- **Preferences** (paper theme, typography, gestures, translate languages) in
  a local DataStore file.
- **Local crash logs** (only if a crash happens) inside `files/logs`. These
  never leave the device unless you choose to share them yourself.

## Translating selected text

READR has no translation API and no keys. When you select text and tap
**Translate**, READR asks your **browser** to open the official Google
Translate web app with exactly the text you selected. Your browser makes
that request — READR itself sends nothing unless you tap Translate.

## Removing your data

Removing a document from the shelf releases its access permission, deletes
its generated cover and its bookmarks. Uninstalling the app removes
everything READR has stored.
