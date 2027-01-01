<div align="center">

<img src="docs/icon.png" alt="READR icon" width="140"/>

# READR

**A Better Way to Read.**

A beautiful, lightweight, offline-first e-book & document reader for Android.

PDF · EPUB · DOCX · TXT

[![Platform](https://img.shields.io/badge/platform-Android-green)](#)
[![Language](https://img.shields.io/badge/language-Kotlin-orange)](#)
[![UI](https://img.shields.io/badge/ui-Jetpack%20Compose-blue)](#)
[![License](https://img.shields.io/badge/license-Apache%202.0-red)](#)
[![Release](https://img.shields.io/github/v/release/hasib-insights/READR)](https://github.com/hasib-insights/READR/releases/latest)
[![Min SDK](https://img.shields.io/badge/minSdk-24-informational)](#)

</div>

---

## About READR

READR is a personal digital bookshelf. It opens four of the most common
document formats and prints them on a choice of realistic paper surfaces —
starting with **Warm Cream Paper** and a subtle grain texture — so reading on
a phone feels like reading a printed book rather than staring at a screen.

Everything works offline. There is no login, no advertising and no
analytics: your documents and reading data never leave your device. Since
1.3.0 the app carries one narrow network permission used **only** to check
GitHub Releases for updates (see [In-app updates](#in-app-updates)) —
nothing about your documents or reading is ever uploaded.

## Download READR


### Latest Android version

[Download READR APK](https://github.com/hasib-insights/READR/releases/latest/download/READR.apk)

[View all releases](https://github.com/hasib-insights/READR/releases/latest)

Current version: **1.4.1** (selection-alignment build 1.4.1.1, released 2027-01-01) · Requires Android 7.0 (API 24) or newer.

> **The app updates itself.** From 1.3.0 on, READR checks GitHub Releases at
> launch and offers one-tap updates in a Material 3 dialog — see
> [In-app updates](#in-app-updates). One caveat: **every release published
> so far** (through 1.4.1.1) was built with a temporary per-run signing
> key, so Android refuses to install a newer release over an older one —
> each update needs a one-time uninstall first (which resets the local
> bookshelf). Once the repository's release-keystore secrets are configured
> (see the signing setup packaged with 1.4.0), every later version updates
> in place normally.

## Main features

- **Home** — READR, "A Better Way to Read.", one **Open Document** action
  and a clean bookshelf of recently opened documents. Documents open **in
  place** through the Storage Access Framework: no copying, no uploading,
  access you can revoke at any time.
- **Reading Room** — a distraction-free reader: chrome hides while you read,
  the app resumes exactly where you stopped, and page & chapter navigation is
  always one tap away.
- **Vertical & horizontal page navigation** — choose how pages move: pages
  stacked with smooth touch scrolling, or one page at a time with swipe
  left/right turns. A small **[ Vertical | Horizontal ]** selector in the top
  bar switches while you read and keeps your position; the choice is
  remembered and applied to every document you open afterwards. Pinch zoom
  and text selection work in both modes, and zooming never turns a page by
  accident.
- **In-app updates** — READR checks the latest GitHub Release at launch and,
  when a newer version exists, offers it in a sage-green Material 3 dialog
  with the current version, the new version, the release notes and a
  one-tap **Update now** flow: APK download with live progress, integrity
  verification, then the system installer. **Later** silences the prompt for
  the session; a failed download offers **Try again**. Your bookshelf,
  reading positions, bookmarks and settings survive every update untouched.
- **Paper Studio** — eight reading surfaces (Warm Cream, Classic White,
  Vintage, Recycled, Parchment, Sepia, Soft Gray, Dark Reading Mode) with a
  live preview and three grain intensities, in the reader's settings sheet.
- **Eye Comfort** — warm reading mode, custom page & text colours, font size
  and family, line spacing, margins and brightness controls, one tap away in
  the reader's settings sheet.
- **Bookmarks & progress** — bookmark any page or paragraph, track reading
  progress per document, continue any book in one tap.
- **Selection actions** — long-press a paragraph in EPUB, DOCX or TXT to
  copy it, highlight it, or translate it through the official Google
  Translate web app (keyless, opt-in, only the selected text is sent).
- **Brightness gesture** — optional vertical swipe along the left edge to
  adjust brightness, with a temporary indicator and sensitivity settings.
- **Document details** — cover, title, author, format, size, length, import
  and last-opened dates, progress and bookmark management.
- **Generated covers** — attractive fallback covers designed on-device for
  documents without embedded artwork.

## Supported document formats

| Format | Engine | Capabilities |
| --- | --- | --- |
| PDF | Android `PdfRenderer` | Smooth streamed page rendering, fit-width / whole-page, pinch zoom in & out (finger-anchored), double-tap zoom anchored on the tap, pan, page navigation, bookmarks, dark rendering filter |
| EPUB 2/3 | Built-in EPUB engine | Package/spine parsing, chapter navigation, TOC titles, inline images, adjustable typography & paper |
| DOCX | Built-in OOXML reader | Paragraphs & headings via outline levels, bold/italic/underline, list items, simple tables |
| TXT | Built-in chunked loader | Encoding detection (UTF-8/16, GBK, Windows-1252), streamed paragraph loading for large files, full typography controls |

> DOCX is read, not rendered: complex Word layouts (text boxes, headers &
> footers, floating objects) are not reproduced. EPUB CSS styling is not
> applied — READR deliberately uses its own paper & typography for a
> consistent reading experience.

## Paper Studio

The reading screen uses a subtle, realistic paper grain texture by default —
**Warm Cream Paper at Low intensity is selected automatically on first
launch**. The texture is lightweight (one tiled asset, drawn behind the text
so glyphs stay perfectly sharp), and the selected paper applies to EPUB, DOCX
and TXT. PDF keeps its original appearance by default, with an optional dark
rendering filter for night reading. Every paper, typography and comfort
control lives in the reader's settings sheet — tap the tune icon while
reading; since 1.1.0 there is no separate Paper Studio screen.

## Technology stack

- **Kotlin** + **Jetpack Compose** + **Material 3**
- **MVVM** architecture with Kotlin Coroutines & Flow
- **Room** database for library, positions and bookmarks
- **DataStore** preferences for reading settings
- **Android Storage Access Framework** for document access — files are read
  in place with persistable read permissions; nothing is copied (1.1.0)
- Android **PdfRenderer** for PDF (no third-party PDF SDK)
- Hand-built EPUB (zip + XML pull parsing) and DOCX engines — chosen over
  Readium/Apache POI to keep the APK small, fully offline and under READR's
  own styling control
- Coil for cover images, kotlinx.serialization for saved positions

Project layout: `domain/model`, `domain/update` (in-app updater),
`data/db`, `data/prefs`, `data/repo`, `engine/pdf`, `engine/epub`,
`engine/docx`, `engine/txt`, `importer`, `ui/*` (home, reader, details,
settings, update, components, theme), `di`, `util`.

## In-app updates

READR keeps itself current through GitHub Releases — no Play Store, no third
party:

- **At launch** (once per app session, ~2 KB request, silent on any network
  error) READR asks `api.github.com` for the **latest release** of this
  repository.
- The release tag is compared against the installed `versionName` (numeric
  comparison, so `v1.10.0` correctly beats `v1.9.9`). No prompt if you are
  current, the release is a draft/pre-release, or no APK asset is attached.
- When a newer version exists, a Material 3 dialog shows **Installed →
  Latest**, the release notes, **Update now** and **Later**.
- **Update now** streams the APK attached to the release (the asset URL
  comes from the API — nothing is hardcoded), with a live progress bar and
  byte counters. The download is verified for completeness and APK validity
  before the system package installer is launched; you confirm the install
  on Android's own screens ("Install unknown apps" is requested only on the
  first update).
- **Later** suppresses every prompt for the rest of the session — no nagging,
  no repeated dialogs. Downloads are cancelled cleanly or reused if you
  backed out of a finished install.

Everything is local besides the update check itself: bookshelf, reading
positions, bookmarks and preferences are ordinary app data and are
preserved by every update (same applicationId, same signing key — releases
share one signing key once the repository's release-keystore secrets are
configured; until then every release is signed with a fresh ephemeral key
and needs the one-time uninstall described at the top of this file).

## Publishing a release (for maintainers)

Existing READR installs pick up new versions automatically when a GitHub
Release is published correctly. The required recipe:

1. Bump `versionCode` (**+1, always**) and `versionName` in
   `app/build.gradle.kts`. The updater compares `versionName`; Android uses
   `versionCode` to allow the install — if it does not increase, devices
   refuse the update.
2. Build the signed release APK with the release keystore (the keystore is
   never committed; it is read from `READR_KEYSTORE_*` environment variables
   or Gradle properties).
3. Commit, push to `main`, then create the release: tag **`vX.Y.Z`** on the
   pushed commit, a title, and release notes in the body (markdown — the
   in-app dialog renders them as plain text).
4. Attach the APK as an asset named **`READR.apk`** (that name is preferred
   by the updater's asset picker; `.sha256` alongside it is a nice extra).
5. Publish. Installed 1.3.0+ apps show the update dialog on their next
   launch; `releases/latest/download/READR.apk` always points at the newest
   one for manual downloads.

Checklist for a correct release: [x] tag `vX.Y.Z` matches `versionName`
[x] versionCode increased [x] signed with the READR release key (same
certificate as every prior release) [x] asset named `READR.apk` attached
[x] release marked neither draft nor pre-release.

## Privacy

READR is offline-first by design:

- No mandatory login, no accounts.
- No advertisements, no analytics or tracking SDKs.
- Your documents and reading data are never uploaded — the updater's only
  requests are a metadata lookup on `api.github.com` and, when you accept an
  update, the APK download itself.
- The INTERNET permission (1.3.0+) exists solely for the in-app updater; the
  app still has no sync, no telemetry and no third-party network code.
- Documents are read **in place** through the Storage Access Framework —
  nothing is copied out of your storage; metadata and preferences stay
  local.
- Crash logs are written locally only if a crash occurs; nothing is sent
  automatically.

See [docs/PRIVACY.md](docs/PRIVACY.md) for the full statement.

## Installation

1. Download the latest APK from
   [Releases](https://github.com/hasib-insights/READR/releases/latest)
   (or build it yourself below).
2. Open the APK on your Android 7.0+ device and allow installing from that
   source when asked.
3. Tap **Open Document** in READR and pick a PDF, EPUB, DOCX or TXT file —
   it opens right where it lives.

### Building from source

```bash
git clone https://github.com/hasib-insights/READR.git
cd READR
./gradlew :app:assembleDebug          # debug APK
./gradlew :app:testDebugUnitTest      # unit tests
./gradlew :app:assembleRelease        # release APK (debug-signed unless
                                      # release signing properties are set)
```

Requirements: JDK 17 and Android SDK 35 (Android Studio does this
automatically). The output APK is written to
`app/build/outputs/apk/<variant>/`.

### Building from source is fully offline

The project uses only standard Google/Maven Central repositories and needs no
special credentials.

## Source code & contributing

The complete Android Studio project lives in this repository. Contributions
are welcome:

1. Fork the repository and create a branch.
2. Make your change with tests where practical (`app/src/test`).
3. Run `./gradlew :app:testDebugUnitTest` and open a pull request.

Good first issues: EPUB CSS-lite styling, more paper themes,
per-document reading statistics.

## Release history

- **1.4.1** (2027-01-01) — smoother, stable text selection. A finished
  selection no longer clears itself when the finger lifts (the release was
  previously misread as a "tap outside"), taps on the Copy/Translate bar's
  body no longer deselect the text, the highlight is now a soft light blue
  that reads well on cream paper and dark themes, and each selection edge
  gained a larger 44 dp touch disc around a slightly bigger blue dot.
  No new permissions, no new libraries; scrolling, zoom, page navigation
  and themes untouched. ([notes](docs/RELEASE_NOTES.md))
- **1.4.0** (2026-12-28) — text selection, copy & Google Translate.
  Character-level selection with drag handles in every format and both
  reading modes; a real PDF text layer (pdfbox-android) so selection
  follows glyphs instead of the whole-page image; a minimalist sage
  `[ Copy ] [ Translate ]` toolbar near the selection; Translate hands only
  the selected text to the installed Google Translate app (official
  `ACTION_TRANSLATE`), falling back to the official translate.google.com
  web app; scanned/image-only PDF pages say OCR is required instead of
  pretending to be selectable.
  ([notes](docs/RELEASE_NOTES.md))
- **1.3.1** (2026-12-26) — global PDF zoom fix. Zooming a PDF now scales
  **every page together** as one document plane (one shared transform on the
  container, not per page), fixing the bug where the page below drifted up
  and the zoomed page's content spread down while reading a stacked-pages
  PDF. Pages keep their order and positions, the content under the fingers
  stays anchored, the reading position survives zooming, and page-turn /
  column-scroll drags still work at zoom 1. Zoom math is unit-tested.
  ([notes](docs/RELEASE_NOTES.md))
- **1.3.0** (2026-12-25) — in-app update system. READR checks the latest
  GitHub Release at launch (one lightweight, silent request) and offers
  newer versions in a Material 3 dialog with release notes, live download
  progress, APK integrity verification and the system installer; **Later**
  suppresses prompts for the session, and bookshelf/progress/settings
  survive every update. Requires the INTERNET permission for the update
  check only.
  ([notes](docs/RELEASE_NOTES.md))
- **1.2.0** (2026-12-25) — reading experience: two page navigation modes.
  **Vertical mode** stacks pages for smooth touch scrolling; **horizontal
  mode** shows one page at a time with swipe-to-turn. A minimalist
  [ Vertical | Horizontal ] selector lives in the top bar, switching keeps
  the current position, and the preference is saved in DataStore across
  documents and restarts. PDF pages render lazily in vertical mode (a large
  PDF never loads fully into memory), text formats paginate into real pages
  in horizontal mode, and pinch-zoom never fights page navigation.
  ([notes](docs/RELEASE_NOTES.md))
- **1.1.0** (2026-12-25) — stability: second-document freezes and crashes
  fixed (background parsing, display-safe PDF close, correct resource
  ownership); documents open **in place** through the Storage Access
  Framework (no copying, persistable access); minimalist redesign (bottom
  navigation removed, reading controls live in the reader); long-press
  selection with Copy / Translate / Highlight; official keyless Google
  Translate. ([notes](docs/RELEASE_NOTES.md))
- **1.0.2** (2026-11-20) — Paper Studio paper colour cards now respond to
  taps; the selection outline is drawn on top of the paper preview; choosing
  a paper clears any stale Eye Comfort custom colour in the same save.
  ([notes](docs/RELEASE_NOTES.md))
- **1.0.1** (2026-11-19) — back navigation fixes (gesture overlap, system
  back closes reader panels, guarded exit), custom page colours auto-pick a
  readable text colour (WCAG contrast ≥ 3:1), PDF pinch zoom out.
- **1.0.0** (2026-11-15) — first public release.

## License

Released under the [Apache License 2.0](LICENSE).
