# READR 1.2.0 — vertical & horizontal page navigation

READR keeps its minimalist, gesture-based reading; this release adds a choice
of how pages move, without touching the stable file-loading system.

## Two reading modes, one selector

A small **[ Vertical | Horizontal ]** selector sits in the top bar of the
reading screen. It is visible whenever the chrome is visible, it clearly
marks the current mode, and it works while you read — no menu diving, no
large buttons.

- **Vertical mode** stacks pages one below another. A finger drag scrolls
  the column smoothly, pages render on demand as they approach the viewport,
  and the current page is derived from what occupies most of the screen. For
  PDF, pages render lazily into the column: a large document never loads
  fully into memory, the same guarantee the pager always had.
- **Horizontal mode** shows one page at a time. Swipe left for the next
  page, right for the previous one, with the pager's smooth transition and
  page spacing. For EPUB, DOCX and TXT — reflowable text, where a "page"
  must be measured rather than rendered — the reader paginates the block
  stream into viewport-sized pages using the same text metrics the reader
  renders with, chunked so even large books paginate without blocking the
  UI. The page slider, chapter jumps and progress percent all follow the
  measured pages.

## Gestures stay conflict-free

The pinch-zoom handler only claims the pointer stream while a pinch is
actually happening or the page is already zoomed: a plain one-finger drag at
zoom 1 stays unconsumed, so it scrolls the column or turns the page. While
zoomed, drags pan the page and page navigation is disabled — zooming can
never turn a page by accident. Double-tap zooms to a comfortable reading
level anchored under the finger; double-tap again to return to fit-width.

## Position survives everything it should

- Switching modes carries the reading position across: page ↔ page for PDF,
  block ↔ page for text formats.
- The selected mode is stored in DataStore and applied to every document
  opened afterwards — and it survives an app restart.
- Saved positions resume in the mode the document opens with, and changing
  font size or margins in horizontal mode re-paginates while keeping the
  same text under your eyes.

# READR 1.1.0 — stability fixes, open-in-place, minimalist redesign

Fix the bugs first, then simplify. This release does exactly that.

## Stability: the second-document bug is fixed

Three independent root causes were identified by inspecting the existing
code (no guesswork) and each is fixed:

1. **Opening froze the app** — document parsing (EPUB/DOCX engines, TXT
   scanning, PDF renderer startup) ran on the UI thread. The first file
   happened to be small; the second could freeze the screen for seconds or
   trigger an ANR. *All opening and parsing work now runs on a background
   thread.*
2. **Hard crash when leaving a PDF** — closing a document recycled cached
   page bitmaps that the outgoing reading screen could still be drawing
   ("Canvas: trying to use a recycled bitmap"). *Close no longer recycles;
   memory is reclaimed safely right after the screen is gone.*
3. **Text documents corrupted after switching** — a shared cache closed TXT
   file handles while the document could still be alive on the back stack.
   *Handle ownership moved to the reading session; the cache only holds
   handle-free, in-memory documents.*

A cancellation guard additionally ensures no resource can be created after
the reader has been dismissed, and every resource is closed exactly once.

## Documents now open in place (Storage Access Framework)

- "Open Document" uses Android's system file picker
  (`ACTION_OPEN_DOCUMENT`); READR stores the document's content URI together
  with a **persistable read permission**, so it reopens without asking
  again — and the user can revoke access from the system settings at any
  time.
- **PDFs render straight from the content URI — zero copies.**
- EPUB, DOCX and TXT need random access, so they use a transient working
  copy in the app CACHE that is deleted the moment the reading session
  ends. The original file is never modified and never copied into permanent
  storage.
- Removing a book from the shelf releases its access permission.
- READR still has **no INTERNET permission**: nothing is uploaded, ever.

## Minimalist redesign

- **The bottom navigation is gone** (four tabs → none). Paper Studio and
  Eye Comfort live inside the reader's settings sheet — the same paper
  cards, texture chips, custom page/text colours (WCAG-checked), warm mode,
  brightness and gesture sensitivity, exactly where reading happens.
- **Home** is three things: the name and tagline, one "Open Document"
  button, and the bookshelf of recently opened documents (tap to read,
  long-press for Details / Remove).
- **The reading screen** keeps its chrome-on-tap design; the zoom buttons
  were removed (pinch and double-tap remain) and the page slider, chapter
  navigation and settings stay one tap away. Portrait and landscape both
  supported.

## Gesture refinements

- Pinch zoom stays anchored between your fingers; **double-tap zoom now
  anchors on the tap point** (what is under your finger stays under it).
- **Long-press a paragraph** (EPUB, DOCX, TXT) to select it: a small menu
  offers **Copy**, **Translate** and **Highlight** (saved as a bookmark).
  Long-press never fires while scrolling.
- Left-edge vertical swipe adjusts reading brightness, restored on exit.

## Google Translate — official, keyless, opt-in

Translate opens the **official Google Translate web app**
(translate.google.com) in your browser with the selected text prefilled;
source and target languages are chosen in READR and remembered. READR holds
no API keys, does not scrape anything, and adds no internet permission —
your browser makes the request, with exactly the text you selected and
nothing else.

## Files

- `READR.apk` — signed release APK (Android 7.0+), **same release key as
  1.0.1/1.0.2**, so it installs as a normal update over them.
- `READR.apk.sha256` — checksum to verify your download.

---

# READR 1.0.2 — bug-fix release

One fix, no new features and no design changes.

## Paper selection fixed (Paper Studio & Reading Room)
- The paper colour cards in **Paper Studio** — and in the reader's Paper
  Studio sheet — did not respond to taps at all: the tap handler was never
  connected to the paper previews, so every card looked like a button but
  behaved as a static picture. Tapping a paper now applies it immediately:
  the live preview recolours, the selection outline moves, and the choice is
  saved across pages and sessions.
- Selecting a paper also clears any custom page colour picked earlier in Eye
  Comfort (in the same atomic save), so a stale custom colour can no longer
  silently override the paper you just tapped.
- The selection outline is now drawn **on top of** the paper preview instead
  of underneath it, so the selected paper is always clearly highlighted.

The texture-intensity chips, font chips and all other Paper Studio controls
were already working and are unchanged.

## Files

- `READR.apk` — signed release APK (Android 7.0+). Signed with the same
  release key as 1.0.1, so it installs as a normal update (only 1.0.0 needs
  a one-time uninstall first).
- `READR.apk.sha256` — checksum to verify your download

---

# READR 1.0.1 — bug-fix release

Three fixes, no new features and no design changes:

## Back button fixed
- The left-edge brightness gesture no longer sits on top of the reader's back
  button, so the in-app back arrow responds reliably again.
- System back now closes the reader's settings/chapter panels first, then
  returns to the previous screen as before.
- On the home screen, back closes the search panel if it is open; otherwise a
  second press within two seconds exits — a stray press never drops you out
  of the app unexpectedly.

## Page colour selection fixed
- Previously, a custom page colour chosen in Eye Comfort silently overrode
  every later paper selection, so tapping papers in the Reading Room or Paper
  Studio appeared to do nothing. Selecting a paper now always applies that
  colour immediately (and clears the older custom colour), across pages and
  sessions.
- When you pick a custom page colour whose paper is too dark or too light for
  the current text, READR automatically picks the readable text colour from
  the palette (WCAG contrast ≥ 3:1), so the page stays legible.

## PDF zoom-out fixed
- PDFs now support real pinch-to-zoom in AND out (before, only double-tap and
  the toolbar buttons worked).
- Zooming fully out snaps the page back to fit-width and smoothly re-enables
  page scrolling — previously the page could stay stuck in a shifted position.
- Pinch zoom is anchored between your fingers, the page can never be dragged
  out of the viewport while zoomed, and page navigation via swipe or the page
  slider keeps working.

## Files

- `READR.apk` — signed release APK (Android 7.0+). **Note:** this build is
  signed with a new release key (the original keystore was lost in a build
  machine reset), so updating from 1.0.0 requires uninstalling 1.0.0 first.
- `READR.apk.sha256` — checksum to verify your download

---

# READR 1.0.0 — first public release

READR is a beautiful, lightweight, offline-first e-book and document reader
for Android. **A Better Way to Read.**

## Highlights

- Personal digital bookshelf: Continue Reading, Favorites, recents, search,
  sorting and format filtering, grid & list views.
- Reading Room: distraction-free reader with resume-from-last-position,
  bookmarks, progress and adjustable typography.
- Paper Studio: Warm Cream, Classic White, Vintage, Recycled, Parchment,
  Sepia, Soft Gray and Dark Reading Mode — with a subtle paper grain texture
  behind the text (Low / Medium / High intensity). Warm Cream at Low grain is
  the default from the very first launch.
- Eye Comfort: warm reading mode, custom page and text colours, brightness
  controls and an optional left-edge brightness gesture.
- Four formats, real engines: PDF (streamed PdfRenderer), EPUB 2/3, DOCX and
  TXT with encoding detection.
- Fully offline: no login, no ads, no analytics, no internet permission.

## Files

- `READR.apk` — signed release APK (Android 7.0+)
- `READR.apk.sha256` — checksum to verify your download
