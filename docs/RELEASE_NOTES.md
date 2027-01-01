# READR 1.4.1.2 — text selection that survives zooming

Selection was exact at the default zoom; zoom in or out, and it stopped
working. This build fixes the coordinate engine underneath, so selection is
exact at **every** zoom level and after any amount of panning.

## What was wrong

The PDF pages zoom as one document plane: a single scale + pan transform
wrapped around the container that holds every page. Selection math runs in
the plane's *layout* space — the unzoomed, unpanned coordinate space inside
that transform — and the gesture handlers already receive their touch
positions in exactly that space (Compose inverse-maps pointer events through
the zoom layer). But the plane's own measured coordinates were captured
*outside* the zoom layer, so every page slot rect came back **already zoomed
and panned**. At 100% zoom the two spaces coincide and everything looks
correct; at any other zoom level (or after panning) touches and slots were
mapped through different transforms, so long-presses hit the wrong words or
nothing at all, handle grabs were never detected (the zoom claim swallowed
them), and the Copy/Translate toolbar was shifted off the selection by the
zoom being applied twice.

## What's fixed

- **One space for all selection math.** The plane's coordinates are now
  measured inside the zoom layer, from the same space the touch positions
  arrive in. Word hit-testing, drag extension, handle grabbing and the
  toolbar anchors all agree at zoom 100%, 150%, 200% and beyond — and no
  amount of repeated zooming or panning can desynchronise them, because the
  zoom transform simply never enters the equation any more.
- **The Copy/Translate toolbar tracks zoom correctly.** Its screen anchor
  now goes through one shared, unit-tested plane→viewport conversion
  (`PdfZoomMath.planeToViewport`) instead of an ad-hoc copy that applied the
  zoom a second time. The toolbar and the "Copied" pill stay attached to the
  selection at every zoom level and pan offset.
- **Handles keep their 44 dp touch target on screen.** The invisible grab
  disc around each handle was defined in layout pixels, so while zoomed in
  it grew over the neighbouring text and swallowed long-presses meant to
  start a fresh selection. The disc is now divided out by the zoom, keeping
  exactly the same 44 dp size on screen at every zoom level — grabbing a
  handle stays easy, and long-pressing beside it works normally.
- **Zoom math pinned by tests.** New unit tests prove the plane→viewport
  mapping round-trips exactly at every zoom/pan, that a pinch step keeps the
  content under the anchor stationary, that repeated zoom steps accumulate
  without drift, and that the grab disc keeps a constant on-screen size.

Nothing else changed: no new permissions, no new dependencies, no UI or
theme changes, and the previously fixed selection alignment and blank-space
behaviour are untouched. Same 1.4.1 feature set (`versionName` 1.4.1,
`versionCode` 11).

# READR 1.4.1.1 — selection that lands exactly where you touch

The 1.4.1 selection work made selection stable; this build makes it exact.
Touching a word now selects **that** word, on every page, at every zoom
level.

## What's fixed

- **Selection alignment was mapped through the wrong scale.** Selection
  coordinates were converted with the page *bitmap's* pixel width instead
  of the width the page is actually drawn at on screen — a factor of ~1.5×
  on most phones — so a long-press landed on a nearby word and highlight
  boxes drew oversized and shifted off the glyphs. Touches, highlights,
  handles and the Copy/Translate toolbar now all share one measured
  geometry of the drawn page (fit-width scale plus vertical centring,
  exactly how the bitmap is painted), so everything agrees with the text
  on screen, pixel for pixel, in both horizontal and vertical reading
  modes.
- **Empty spaces can no longer be selected.** When a long-press missed
  every word box, the hit-test snapped to the closest word *anywhere* on
  the page — margins, paragraph gaps and blank regions could select a
  random distant word. Word snapping is now strictly bounded: only words
  on the same line band, within a small distance that follows the page's
  real text size, can be picked. Anything farther — page margins, gaps,
  column gutters, the page edge — selects nothing at all.
- **Drags over blank space hold their position.** Extending a selection or
  dragging a handle across a margin or gap keeps the selection exactly
  where it was instead of flinging it to a far-away word.
- **Handles work while zoomed.** The zoom claim used to swallow handle
  drags at magnification, and a still finger resting on a handle fired a
  fresh long-press under it. A press on a handle's 44 dp touch disc now
  belongs to the handle at any zoom level.
- **Highlights stay on the characters.** Highlight rectangles are drawn
  from the selected words' own boxes through the same geometry — they
  cover only the selected words (never the whole line), track multi-line
  selections, and keep their alignment while scrolling and zooming.
  Tapping blank space still clears the selection, as before.

## For testers

Expected result of every selection test: the highlight follows the actual
text precisely, and empty spaces never become highlighted as if they
contained text. Single words, mid-sentence runs, multi-line ranges,
paragraph boundaries, touches on blank space and margins, handle drags in
both directions, and selection after scrolling and zooming are covered by
the selection test suites (79 unit tests, all passing).

## Notes

- This is build **10** on the 1.4.1 version line (`versionName` 1.4.1):
  the selection-engine fix rides on the same 1.4.1 feature set. No new
  permissions, no new dependencies, no UI redesign — the app, its icon
  and all reading themes are unchanged.
- Signing: like every release before it, this APK is signed with the CI's
  ephemeral per-run keystore, so Android refuses to install it over an
  existing READR — uninstall first (this wipes the local bookshelf; move
  documents you care about out or re-import them after). Permanent fix:
  configure the release-keystore secrets described in the README, which
  also stops Play Protect from seeing a brand-new unknown publisher with
  every release.

# READR 1.4.1 — smoother, stable text selection

Selecting text now feels the way it should: press, adjust, lift — and the
selection stays until you tap away.

## What's new

- **Selection survives its own release.** The previous build had a gesture
  flaw: lifting the finger after a long-press was also read as a "tap
  outside", which instantly wiped the word it had just selected. Both the
  text readers (EPUB/DOCX/TXT) and the PDF reader now tell a real tap from
  a finished selection gesture, so a selection — single word, sentence or
  multi-line — stays put when you let go, while you use the toolbar, and
  while you drag the handles. It clears only on a genuine tap outside the
  selection, a page turn, or an explicit Copy/Translate hand-off.
- **Light blue selection highlight.** The sage wash is replaced by a soft,
  light blue that is clearly visible on warm cream paper and in dark
  themes, while the text under it stays readable.
- **Bigger, forgiving selection handles.** The visible dots grow slightly
  (16 dp) and turn a quiet blue to match the highlight; the touch area
  around each selection edge doubles to a 44 dp disc centred on the edge,
  so grabbing and dragging the start or end of a selection is much easier
  without adding any visual clutter.
- **The toolbar owns its own touches.** Tapping the Copy/Translate bar's
  padding, divider or edges used to fall through to the page and deselect
  the text. The bar now swallows taps on its whole body; the Copy and
  Translate buttons behave exactly as before.

## Notes

- Nothing else changed: scrolling, page navigation, pinch zoom, the
  brightness gesture, bookmarks, reading themes, file loading, the
  bookshelf and the Paper Studio are untouched, and no dependency was
  added or removed (versionCode 9).
- If Google Play Protect flags READR on install, that verdict is about the
  APK's unknown-developer reputation (and READR's update-installer
  permission), not this change: v1.4.0 added no permissions and no
  libraries. Play Protect's own "Details → report this app as fine" flow is
  the right way to clear a false positive; do not disable protection.

# READR 1.4.0 — text selection, copy & Google Translate

Select, copy and translate while reading — with a real text layer in PDFs.

## What's new

- **Character-level text selection** in every format: long-press selects the
  word under the finger, dragging extends the selection across lines, and
  two sage handles fine-tune the edges — in both Vertical and Horizontal
  reading modes. Plain drags still scroll and turn pages, taps still toggle
  the chrome, and pinch zoom still owns multi-finger gestures.
- **PDF gets a real text layer.** A new extraction engine (pdfbox-android,
  pure Java, no native code) reads the same document the renderer draws and
  produces words with their exact boxes, so selection follows the glyphs
  instead of grabbing the whole page as an image. Word boxes are hit-tested
  against the rendered page and stay accurate through the plane zoom.
- **A minimalist selection toolbar** floats near the selection — exactly
  `[ Copy ]  [ Translate ]`, nothing else. It hides when the selection
  clears and shows a quiet "Copied" pill after copying.
- **Translate goes straight to Google Translate.** One tap on Translate
  hands only the selected text to the installed Google Translate app via
  the official `ACTION_TRANSLATE` intent (Android 13+; on older versions it
  falls through automatically). If the app is not installed, READR opens
  the official translate.google.com web app with the text prefilled — no
  scraping APIs, no keys, no paid cloud APIs, nothing sent automatically.
- **Scanned pages are treated honestly.** An image-only PDF page has no
  text layer, so long-pressing it shows a hint — "Scanned page — OCR is
  needed for text selection" — instead of pretending text is selectable.

## Notes

- **Updating from 1.3.1 or older: uninstall first.** Releases up to 1.3.1
  were each built with a temporary per-run signing key, so Android refuses
  to install 1.4.0 over them (the app disappears; data resets — a device
  backup may offer to restore it). Installing 1.4.0 fresh works normally.
  From 1.4.0 on, configure the repository's release-keystore secrets (see
  `SETUP-SIGNING.md` in the release package) and every later version
  updates in place again.
- The translate sheet with manual language pickers is superseded by the
  direct flow: Google Translate handles source/target detection itself. The
  saved target language from 1.3.0 still drives the web fallback.
- Extraction runs lazily per page, is cached for a handful of pages and
  streams from the existing file descriptor — no full-document load, no
  extra memory on low-RAM devices, and the app stays offline-first.
- `versionCode 8`, `versionName 1.4.0`.

---

# READR 1.3.1 — global PDF zoom fix

One focused fix, no new features: zooming a PDF now zooms **every page
together**, and pages can no longer jump above or below each other while
zooming.

## What was wrong

Each PDF page applied the shared zoom and pan values through its own
transform, scaled around **its own centre**, while the pan offset was
anchored around the pinch position on **the page under the fingers**. With
pages stacked in the scrolling column, the pan computed for page N was then
applied to pages N±1 in their own, different coordinate frames: the sibling
page drifted upward, the zoomed page's content spread downward, and pages
appeared to swap places. One shared offset can never be correct for several
different anchor frames — so the per-page transform was the root cause, not
a tuning problem.

## The fix

- **One document plane.** The scale + pan transform now lives on the
  container that holds every page (both the pager and the scrolling
  column), instead of on each page. Zooming enlarges or reduces **all pages
  simultaneously by exactly the same scale**, laid out as a single plane —
  page order, slots and relative positions are preserved by construction at
  every zoom level.
- **Fingers stay anchored.** The pinch centroid math runs against the
  viewport, so the page content under your fingers remains at the same
  screen position throughout the gesture, in both modes.
- **Reading position survives zooming.** The transform is purely visual
  (applied after layout): the current page, the scroll offset and the page
  slider are untouched, and vertical scrolling stays smooth at zoom 1 and
  after returning to it.
- **Navigation still owns plain drags.** The gesture handler now intercepts
  pointers one pass earlier (an ancestor of the pager/column), so a pinch is
  claimed before the scrollable reacts, while a plain one-finger drag at
  zoom 1 still turns pages / scrolls the column exactly as before. While
  zoomed, drags pan the document and page turns stay locked, as in 1.2.0.
- **The zoom math is unit-tested.** The anchor, clamp and step equations
  moved into a pure `PdfZoomMath` object with tests proving the
  finger-anchored stationarity, the pan bounds and that two points on
  different pages keep their relative distance under zoom.

Vertical page mode, horizontal page mode, pinch in/out, double-tap zoom,
the dark PDF filter, fit-width rendering, page slider and bookmarks are all
unchanged. `versionCode 7`, `versionName 1.3.1`.

---

# READR 1.3.0 — in-app update system

READR now keeps itself current straight from GitHub Releases — no Play
Store, no manual sideloading chains, and no change to the app's offline
core.

## Check once, quietly, at launch

Every time READR starts it asks `api.github.com` for the **latest release**
of the repository — one small request, once per session, with short
timeouts. If there is nothing newer, or the network is unavailable, or
GitHub rate-limits the device, READR stays completely silent: the launch
looks and behaves exactly like before. The chosen release must be a
published (non-draft, non-pre-release) version with an APK attached.

## The update dialog

When the release tag is a strictly newer version than the installed one
(numeric comparison — `v1.10.0` correctly beats `v1.9.9`, malformed tags
never trigger anything), a sage-green Material 3 dialog appears over
whatever screen you are on:

- **Current version → latest version** as two soft pills with an arrow.
- The **release notes**, rendered as readable plain text straight from the
  release body.
- **Update now** — starts the download; **Later** — closes the dialog and
  suppresses every further prompt for the rest of the session, so there is
  no nagging and no repeated popup until the app is restarted.

## Download → verify → install

Tapping **Update now** streams the APK attached to the release — the asset
URL comes from the API response, nothing is hardcoded — with a live
progress bar, percentage and byte counters (16 KB chunks, ~1% progress
steps). When the bytes are in, the file is verified: exact size match
against the release asset and an APK/ZIP header check. Only then is the
system package installer launched with the verified file; Android shows its
own confirmation screens and asks for "Install unknown apps" permission on
the first update only.

Failures stay graceful and local: network errors, timeouts, incomplete or
damaged downloads produce a friendly message with **Try again** / **Later**
— never a crash, never a partial install. A completed APK that you backed
out of is reused on the next attempt instead of being downloaded twice, and
cancelling mid-download deletes the partial file cleanly.

## Your data survives the update

The update is a normal Android package update: same applicationId
(`com.readr.app`), same release signing key, strictly increasing
versionCode. Bookshelf, reading positions, bookmarks, highlights,
preferences and paper settings all survive — no export or backup is needed.

## Under the hood

- `domain/update/UpdateLogic.kt` — version parsing/comparison and markdown
  release-note cleanup (pure JVM, unit-tested).
- `domain/update/GitHubRelease.kt` — kotlinx.serialization DTOs for the
  Releases API and the APK asset picker (prefers `READR.apk`, ignores
  checksums and debug builds).
- `domain/update/UpdateManager.kt` — the state machine: check, prompt,
  download, verify, install; one network check per session, silent failure,
  cached-APK reuse.
- `ui/update/UpdateDialog.kt` — the Material 3 dialog using the shared
  sage-green scheme.
- Manifest: `INTERNET` (update check/download only) and
  `REQUEST_INSTALL_PACKAGES`; a `FileProvider` serves the verified APK to
  the installer. `versionCode 6`, `versionName 1.3.0`.

---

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
