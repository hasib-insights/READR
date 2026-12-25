# Privacy

READR is built offline-first. This page explains exactly what the app does and
does not do with your data.

## What READR does NOT do

- **No internet access.** The app does not request the `INTERNET` permission.
  It is technically impossible for READR itself to upload anything or talk to
  any server.
- **No accounts or login.**
- **No advertising, no analytics, no tracking SDKs.**
- **No automatic cloud backups of your documents.** Standard Android device
  backups may include app-private files; you can disable that in your device
  settings.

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

## The one online action: Translate

READR has no translation API, no keys and no internet permission. When you
select text and tap **Translate**, READR asks your **browser** to open the
official Google Translate web app with exactly the text you selected. Your
browser makes that request — READR itself stays fully offline, and nothing
is sent unless you tap Translate.

## Removing your data

Removing a document from the shelf releases its access permission, deletes
its generated cover and its bookmarks. Uninstalling the app removes
everything READR has stored.
