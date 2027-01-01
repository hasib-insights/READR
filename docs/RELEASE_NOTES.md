# READR 1.4.2 — handles below the text, selection at every zoom, honest update checks

Three fixes in one release: the selection handles moved below the selected
text (the standard Android look), grabbing and dragging them now works at
every zoom level, and the update prompt no longer asks for a version that is
already installed.

## 1. Both selection handles now sit below the selected text

- The start handle anchors to the **bottom-left corner** of the first
  selected word and the end handle to the **bottom-right corner** of the
  last selected word — both teardrops hang under the text and point up at
  the selection edge, matching the selection behaviour of the standard
  Android text UI.
- The touch surface grew to a **48 dp box** around each teardrop and is the
  same rectangle you see and grab — easy to catch with a finger, at the tip
  and on the dot below it.
- Dragging either handle extends or shrinks the selection across lines and
  paragraphs; a drag that ends over blank space changes nothing instead of
  jumping.
- Same behaviour in the PDF reader and in EPUB/DOCX/TXT books.

## 2. Text selection and handles work at every zoom level

- The grab area is now the handle's own touch box in the document's layout
  space. Previously the grab disc was kept at a fixed 44 dp *on screen* by
  dividing it out by the zoom, while the drawn dot grew *with* the zoom —
  past roughly 140% the visible dot escaped its own grab area, and grabbing
  a handle while zoomed in was swallowed by the zoom claim and restarted
  the selection instead of moving it.
- The drag base is the point the user grabs, so the selection edge follows
  the finger exactly — no jump at grab time.
- Fixed a bug that froze a handle after its first adjustment step: the
  drag base was stored per selection object, and every adjustment replaced
  that object mid-drag, wiping the base.
- A second finger landing mid-selection-drag now switches cleanly to
  pinch-zoom instead of fighting over the pointer; pinch, pan and
  long-press selection keep coexisting at every zoom level.
- The Copy/Translate toolbar clears the hanging handles when it drops
  below the selection and is clamped inside the viewport.

The zoom coordinate engine shipped between 1.4.1 and 1.4.2 (touches, page
slots and handles all measured in one unzoomed plane space, and the
toolbar anchored through one shared plane→viewport conversion) is part of
this release — selection is exact at 100%, 150%, 200% and beyond, and
repeated zooming and panning cannot desynchronise it.

## 3. The update prompt stops repeating

- **Root cause:** the 1.4.1.1 hotfix was published with the app's
  versionName still reading "1.4.1", so after installing it the app still
  compared itself against the newer "v1.4.1.1" release tag and prompted on
  every launch — forever. "Later" only silenced the dialog for the current
  session, so every restart asked again.
- The installed version is read fresh from PackageManager on every start
  (versionCode only gates installability; the release tag is the update
  source of truth). This build is 1.4.2 (versionCode 12), so after
  installing it, `releases/latest` is not newer and stays quiet.
- Tapping "Later" now also remembers the exact release across restarts in
  a tiny private preference — the same release never prompts again, while
  a genuinely newer release re-prompts as normal.
- A unit test now pins the whole loop: hotfix tag vs. installed base
  version, dismissed-release suppression, and re-prompting for newer tags.

## Also

- No new permissions, no new dependencies, no behavioural changes to the
  file-loading system, Copy, Quote, Translate, Dictionary or Bookmarks.
- 91 unit tests pass (13 suites), including the new update-loop and
  handle-anchor regression tests.
