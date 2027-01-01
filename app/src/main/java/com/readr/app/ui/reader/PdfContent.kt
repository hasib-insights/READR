package com.readr.app.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.readr.app.domain.model.ReadingMode
import com.readr.app.domain.model.ReadingPrefs
import com.readr.app.engine.pdf.PdfPageText
import com.readr.app.engine.pdf.PdfReader
import com.readr.app.engine.pdf.PdfTextLayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Invert-with-preserve filter for a comfortable dark PDF reading mode. */
private fun darkFilter(): ColorFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 1f,
            0f, -1f, 0f, 0f, 1f,
            0f, 0f, -1f, 0f, 1f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)

/** Zoom bounds shared by pinch gestures and double-tap. */
internal const val PDF_MIN_ZOOM = 1f
internal const val PDF_MAX_ZOOM = 5f
internal const val PDF_DOUBLE_TAP_ZOOM = 2.4f

/** Below this, zoom counts as fully zoomed out and offsets reset exactly. */
internal const val PDF_RESET_EPSILON = 0.02f

/**
 * Touch forgiveness for PDF selection, scaled by the median word height of
 * the page so it follows the real text size of every document:
 *
 *  - [WORD_TOUCH_TOLERANCE]: how far outside a word box a touch may land
 *    and still select that word (a finger covering the glyph edge);
 *  - [WORD_SNAP_DISTANCE_RATIO]: how far a missed touch may sit from a word
 *    on the same line band and still snap to it. Anything farther — page
 *    margins, paragraph gaps, inter-column space — selects nothing at all.
 */
internal const val WORD_TOUCH_TOLERANCE = 0.25f
internal const val WORD_SNAP_DISTANCE_RATIO = 0.75f

/**
 * A character selection on one PDF page, word-snapped: the text layer gives
 * words with boxes, so selection always covers whole words and highlights
 * follow the real glyphs.
 */
class PdfSelection(
    val pageText: PdfPageText,
    val firstWord: Int,
    val lastWord: Int,
) {
    val text: String get() = pageText.textOf(firstWord, lastWord)
}

/**
 * Gesture side of PDF selection, driven by the plane handler so long-press
 * selection coexists with pan, pinch, page turns and column scrolling at
 * every zoom level.
 */
private interface PdfSelectionDriver {
    /** Long-press at a plane (viewport layout) position; true when a selection started. */
    fun onLongPress(planePos: Offset): Boolean

    /** Drag-extend toward a plane position (same gesture as the long-press). */
    fun onExtend(planePos: Offset)

    /** Handle adjustment: page-local pixel point, [isStart] = leading edge. */
    fun onEdge(pageText: PdfPageText, isStart: Boolean, pagePoint: Offset)

    /**
     * True when [planePos] lands inside one of the current selection's
     * handle touch discs. The plane handler hands such gestures over to the
     * handle untouched — at any zoom level — so grabbing a handle never
     * restarts a selection and is never swallowed by the zoom claim.
     */
    fun isOnHandle(planePos: Offset): Boolean

    /** Drop the selection. */
    fun clear()
}

/**
 * PDF reading surface, in either navigation mode:
 *
 *  - **Horizontal**: one page at a time in a pager, swipe to turn.
 *  - **Vertical**: pages stacked in a lazy column, finger drag scrolls, pages
 *    render on demand so a large PDF never loads fully into memory.
 *
 * Zoom is GLOBAL — one scale and one pan transform the whole document plane
 * (the container that holds every page), so all pages zoom together and keep
 * their order, slots and relative positions at every zoom level. The gesture
 * handler runs on the container in the Initial pointer pass: an ancestor sees
 * events before the pager/column, so pinches are claimed cleanly while
 * unconsumed one-finger drags at zoom 1 still reach page navigation, and a
 * long-press — at any zoom — starts word selection on the page under the
 * finger via the document's text layer.
 *
 * Selection UI: highlight boxes and sage handles render inside the page (they
 * zoom with the document); the Copy/Translate toolbar floats in screen space
 * above the selection and tracks zoom, pan and scroll live. Scanned pages
 * have no text layer — READR says so instead of pretending text is
 * selectable.
 */
@Composable
fun PdfContent(
    content: ReaderContent.Pdf,
    prefs: ReadingPrefs,
    mode: ReadingMode,
    pagerState: PagerState,
    listState: LazyListState,
    zoom: MutableState<Float>,
    pan: MutableState<Offset>,
    selection: MutableState<PdfSelection?>,
    onTranslate: (String) -> Unit,
    onTap: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewportWpx = constraints.maxWidth
        val viewportHpx = constraints.maxHeight
        val pageSize = remember(content.reader) { content.reader.firstPageSize }
        val aspect = pageSize.first.toFloat() / pageSize.second.toFloat()
        val targetWidth = if (prefs.pdfFitWidth) {
            (viewportWpx * 1.5f).toInt().coerceIn(600, 2000)
        } else {
            ((viewportHpx * aspect) * 1.5f).toInt().coerceIn(600, 2000)
        }

        val textLayer = remember(content.reader) {
            PdfTextLayer {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(content.reader.openTextSource())
            }
        }
        DisposableEffect(content.reader) {
            onDispose { textLayer.close() }
        }
        val scope = rememberCoroutineScope()
        val clipboard = LocalClipboardManager.current
        var copiedFlash by remember { mutableStateOf(false) }
        var ocrHint by remember { mutableStateOf(false) }

        // Warm up the text layer for the page being read, so long-press
        // selection hits the cache instantly. Extraction is lazy, cached and
        // capped (a handful of pages), which keeps RAM flat on low-end devices.
        LaunchedEffect(mode, content) {
            if (mode == ReadingMode.HORIZONTAL) {
                snapshotFlow { pagerState.currentPage }.collectLatest { textLayer.page(it) }
            } else {
                snapshotFlow { listState.firstVisibleItemIndex }.collectLatest { textLayer.page(it) }
            }
        }
        LaunchedEffect(ocrHint) {
            if (ocrHint) {
                delay(2400)
                ocrHint = false
            }
        }

        // ---- measured page geometry: the one source of truth ------------
        //
        // Every rendered page reports its own layout coordinates; the slot
        // rect it occupies in plane pixels and the fit-width geometry built
        // from it drive ALL selection math — touches, highlights, handles
        // and toolbar anchors. Because the geometry is measured from what
        // was actually laid out, it always agrees with the drawn bitmap:
        // page size differences, the column's content padding, page spacing
        // and pager offsets are all already inside these coordinates.
        //
        // THE SPACE CONTRACT (what fixed selection after zooming):
        //
        // Everything here lives in PLANE LAYOUT space — the coordinate
        // space inside the plane's graphicsLayer, unzoomed and unpanned.
        // Both sides of the mapping must be in this space:
        //
        //  - the gesture handlers receive positions here, because Compose
        //    hit-testing inverse-maps pointer positions through every
        //    graphicsLayer between the screen and the node (NodeCoordinator
        //    .hitTestChild -> fromParentPosition -> layer.mapOffset
        //    inverse), and the handlers sit INSIDE the plane's layer;
        //
        //  - slotOf() must therefore also stay inside the layer: the
        //    plane's coordinates are captured by an onGloballyPositioned
        //    placed AFTER .graphicsLayer in the modifier chain, so
        //    localPositionOf(page) crosses no layer and returns pure
        //    layout offsets. Capturing them OUTSIDE the layer instead made
        //    slot rects carry the live zoom and pan — at zoom 1 the two
        //    spaces coincided and selection looked right, but the moment
        //    the user zoomed or panned, touches and slots disagreed and
        //    every word hit-test, handle grab and toolbar anchor was
        //    mapped with the wrong transform.
        val pageCoords = remember { mutableStateMapOf<Int, LayoutCoordinates>() }
        var planeCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

        /**
         * Slot rect of [page] in plane LAYOUT pixels (unzoomed, unpanned —
         * see the space contract above), or null before first layout. The
         * zoom transform must never appear in this rect: it is re-applied
         * exactly once, when anchors go to the screen via [PdfZoomMath]
         * .planeToViewport, and never by the geometry itself.
         */
        fun slotOf(page: Int): Rect? {
            val pageC = pageCoords[page] ?: return null
            val plane = planeCoords ?: return null
            if (!plane.isAttached || !pageC.isAttached) return null
            return runCatching {
                val topLeft = plane.localPositionOf(pageC, Offset.Zero)
                Rect(
                    topLeft,
                    Offset(topLeft.x + pageC.size.width, topLeft.y + pageC.size.height),
                )
            }.getOrNull()
        }

        /**
         * Drawn geometry of [page]: scale and vertical centring exactly as
         * ContentScale.FillWidth draws the bitmap inside the slot. Built
         * from the LAYOUT slot, so it is identical at every zoom level —
         * zooming scales the layer, never the layout. The bitmap's own
         * pixel width ([targetWidth]) must NEVER be used here — it is a
         * render-resolution detail, not an on-screen size, and mapping
         * touches with it is what misaligned selection.
         */
        fun geometryOf(page: Int): PdfPageGeometry? {
            val slot = slotOf(page) ?: return null
            val size = runCatching { content.reader.pageSize(page) }.getOrNull() ?: return null
            if (size.first <= 0 || size.second <= 0) return null
            return PdfPageGeometry.fitWidth(
                size.first.toFloat(), size.second.toFloat(),
                slot.width, slot.height,
            )
        }

        /** Slot-local point -> plane point. */
        fun planePoint(page: Int, slotPt: Offset): Offset {
            val slot = slotOf(page) ?: return slotPt
            return Offset(slot.left + slotPt.x, slot.top + slotPt.y)
        }

        /** The page whose measured slot contains the point; state fallback pre-layout. */
        fun pageUnder(planePos: Offset): Int =
            pageCoords.keys.firstOrNull { slotOf(it)?.contains(planePos) == true }
                ?: when (mode) {
                    ReadingMode.HORIZONTAL -> pagerState.currentPage
                    else -> listState.layoutInfo.visibleItemsInfo
                        .firstOrNull { planePos.y >= it.offset && planePos.y <= it.offset + it.size }
                        ?.index ?: -1
                }

        val handleHalfPx = with(LocalDensity.current) {
            (SELECTION_HANDLE_TOUCH_DP / 2f).dp.toPx()
        }
        val handleDropPx = with(LocalDensity.current) {
            SELECTION_HANDLE_CENTER_DROP_DP.dp.toPx()
        }
        val driver = remember(content, mode, targetWidth) {
            object : PdfSelectionDriver {

                /**
                 * Word hit-test with forgiveness that follows the page's own
                 * text size: direct box hit (with a small glyph-edge
                 * tolerance) first, then a bounded snap on the same line
                 * band. Blank space beyond those limits returns -1.
                 */
                fun hitWord(pt: PdfPageText, x: Float, y: Float): Int {
                    val h = pt.medianWordHeight
                    return pt.wordAt(x, y, h * WORD_TOUCH_TOLERANCE)
                        .takeIf { it >= 0 }
                        ?: pt.nearestWordNear(x, y, h * WORD_SNAP_DISTANCE_RATIO)
                }

                override fun onLongPress(planePos: Offset): Boolean {
                    val page = pageUnder(planePos)
                    if (page < 0) return false
                    val pt = textLayer.peek(page)
                    if (pt == null) {
                        // Not extracted yet — warm it up; the next long-press hits.
                        scope.launch { textLayer.page(page) }
                        return false
                    }
                    if (!pt.hasText) {
                        // Image-only page: no text layer exists. Say so.
                        ocrHint = true
                        return false
                    }
                    val slot = slotOf(page) ?: return false
                    val geom = geometryOf(page) ?: return false
                    val pagePt = geom.toPage(Offset(planePos.x - slot.left, planePos.y - slot.top))
                    val w = hitWord(pt, pagePt.x, pagePt.y)
                    if (w < 0) return false // margin or blank area: nothing to select
                    selection.value = PdfSelection(pt, w, w)
                    return true
                }

                override fun onExtend(planePos: Offset) {
                    val sel = selection.value ?: return
                    val page = sel.pageText.page
                    val slot = slotOf(page) ?: return
                    val geom = geometryOf(page) ?: return
                    val pagePt = geom.toPage(Offset(planePos.x - slot.left, planePos.y - slot.top))
                    val w = hitWord(sel.pageText, pagePt.x, pagePt.y)
                    // Over a margin, a gap or past the page edge: keep the
                    // selection exactly where it is instead of jumping to a
                    // far-away word.
                    if (w < 0) return
                    // The anchor is where the long-press landed; drag grows or
                    // shrinks the range from there.
                    val anchor = min(sel.firstWord, sel.lastWord)
                    selection.value = PdfSelection(sel.pageText, minOf(anchor, w), maxOf(anchor, w))
                }

                override fun onEdge(pageText: PdfPageText, isStart: Boolean, pagePoint: Offset) {
                    val sel = selection.value ?: return
                    val geom = geometryOf(pageText.page) ?: return
                    val pagePt = geom.toPage(pagePoint)
                    val w = hitWord(pageText, pagePt.x, pagePt.y)
                    // Handles must never fling the selection across blank
                    // space: a drag that ends on nothing changes nothing.
                    if (w < 0) return
                    selection.value = if (isStart) {
                        PdfSelection(pageText, minOf(w, sel.lastWord), sel.lastWord)
                    } else {
                        PdfSelection(pageText, sel.firstWord, maxOf(w, sel.firstWord))
                    }
                }

                override fun isOnHandle(planePos: Offset): Boolean {
                    val sel = selection.value ?: return false
                    val page = sel.pageText.page
                    val geom = geometryOf(page) ?: return false
                    val slot = slotOf(page) ?: return false
                    val start = planePoint(page, sel.startAnchorSlot(geom))
                    val end = planePoint(page, sel.endAnchorSlot(geom))
                    // The grab area is the handle's own touch box, in PLANE
                    // LAYOUT space — exactly the rectangle that is drawn, so
                    // grab area and touch surface coincide at every zoom
                    // level. (The previous 44 dp screen disc shrank as
                    // 1/zoom in plane space while the drawn dot grew with
                    // the zoom: past ~140% the dot visually escaped its own
                    // grab area, and grabbing a handle while zoomed in was
                    // swallowed by the zoom claim and restarted the
                    // selection instead.) The box already measures 48 dp on
                    // screen at zoom 1, so the standard touch-target size
                    // holds without any zoom correction.
                    return planePos.isWithinBox(start + Offset(0f, handleDropPx), handleHalfPx) ||
                        planePos.isWithinBox(end + Offset(0f, handleDropPx), handleHalfPx)
                }

                override fun clear() {
                    selection.value = null
                }
            }
        }

        fun copySelection() {
            val sel = selection.value ?: return
            val text = sel.text
            if (text.isNotBlank()) {
                clipboard.setText(AnnotatedString(text))
                copiedFlash = true
                scope.launch {
                    delay(1200)
                    copiedFlash = false
                }
            }
        }

        fun translateSelection() {
            val sel = selection.value ?: return
            val text = sel.text
            selection.value = null
            if (text.isNotBlank()) onTranslate(text)
        }

        // The document plane: one transform around the viewport for the pager
        // AND the column alike. Layout is never touched — the transform is
        // purely visual (applied after layout), so the reading position,
        // page order and page slots survive zooming untouched.
        //
        // Modifier ORDER is part of the selection contract: the plane's
        // coordinates are captured AFTER .graphicsLayer so they describe the
        // space INSIDE the zoom layer — the same space the gesture handlers
        // below receive their pointer positions in. See the space contract
        // comment above the measured-geometry section.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom.value
                    scaleY = zoom.value
                    translationX = pan.value.x
                    translationY = pan.value.y
                }
                .onGloballyPositioned { planeCoords = it }
                .pdfPlaneGestures(zoom, pan, driver)
                .pdfTapGesture(zoom, pan, selection, onTap),
        ) {
            if (mode == ReadingMode.HORIZONTAL) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    userScrollEnabled = zoom.value <= PDF_MIN_ZOOM + PDF_RESET_EPSILON,
                    pageSpacing = 12.dp,
                    key = { it },
                ) { page ->
                    PdfPageView(
                        reader = content.reader,
                        page = page,
                        targetWidth = targetWidth,
                        dark = prefs.pdfDarkFilter,
                        selection = selection.value?.takeIf { it.pageText.page == page },
                        onEdgeAdjust = { isStart, point ->
                            selection.value?.let { driver.onEdge(it.pageText, isStart, point) }
                        },
                        onCoords = { coords ->
                            if (coords == null) pageCoords.remove(page) else pageCoords[page] = coords
                        },
                        planeCoords = { planeCoords },
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 16.dp),
                ) {
                    items(
                        count = content.pageCount,
                        key = { it },
                        contentType = { "pdf_page" },
                    ) { page ->
                        PdfPageView(
                            reader = content.reader,
                            page = page,
                            targetWidth = targetWidth,
                            dark = prefs.pdfDarkFilter,
                            aspect = aspect,
                            selection = selection.value?.takeIf { it.pageText.page == page },
                            onEdgeAdjust = { isStart, point ->
                                selection.value?.let { driver.onEdge(it.pageText, isStart, point) }
                            },
                            onCoords = { coords ->
                                if (coords == null) pageCoords.remove(page) else pageCoords[page] = coords
                            },
                            planeCoords = { planeCoords },
                        )
                    }
                }
            }
        }

        // Screen-space selection toolbar: above the selection when it fits,
        // below it otherwise, clamped inside the viewport. The position is
        // recomputed at layout time from live zoom, pan and list state, so
        // the toolbar tracks pinch, pan and scrolling in real time.
        val toolbarSize = remember { mutableStateOf(IntSize.Zero) }
        val sel = selection.value
        if (sel != null) {
            val margin = with(LocalDensity.current) { 8.dp.toPx() }
            // Room the hanging handles need below the last selected line,
            // in screen pixels — they are drawn in plane space, so on
            // screen they scale with the zoom.
            val handleClearPx = with(LocalDensity.current) { 22.dp.toPx() } * zoom.value
            SelectionToolbar(
                onCopy = ::copySelection,
                onTranslate = ::translateSelection,
                modifier = Modifier
                    .onSizeChanged { toolbarSize.value = it }
                    .offset {
                        val page = sel.pageText.page
                        val slot = slotOf(page)
                        val geom = geometryOf(page)
                        if (slot == null || geom == null) {
                            IntOffset.Zero
                        } else {
                            // Plane layout point -> screen point through the
                            // plane transform, via the shared, unit-tested
                            // zoom math — never an ad-hoc copy of it.
                            fun toScreen(pagePoint: Offset): Offset =
                                PdfZoomMath.planeToViewport(
                                    planePoint(page, geom.toSlot(pagePoint)),
                                    zoom.value,
                                    pan.value,
                                    IntSize(viewportWpx, viewportHpx),
                                )
                            val (b0, b1) = sel.pageText.endBoxes(sel.firstWord, sel.lastWord)
                            val topAnchor = toScreen(Offset(b0.left, b0.top))
                            val bottomAnchor = toScreen(Offset(b1.right, b1.bottom))
                            val aboveY = topAnchor.y - toolbarSize.value.height - margin
                            // Below the selection the toolbar must clear the
                            // handles hanging under the last line.
                            val y = if (aboveY >= margin) {
                                aboveY
                            } else {
                                bottomAnchor.y + handleClearPx
                            }.coerceIn(
                                margin,
                                (viewportHpx - toolbarSize.value.height - margin).coerceAtLeast(margin),
                            )
                            val x = topAnchor.x.coerceIn(
                                margin,
                                (viewportWpx - toolbarSize.value.width - margin).coerceAtLeast(margin),
                            )
                            IntOffset(x.roundToInt(), y.roundToInt())
                        }
                    },
            )
            CopiedPill(
                visible = copiedFlash,
                modifier = Modifier
                    .offset {
                        val page = sel.pageText.page
                        val slot = slotOf(page)
                        val geom = geometryOf(page)
                        if (slot == null || geom == null) {
                            IntOffset.Zero
                        } else {
                            val (b0, b1) = sel.pageText.endBoxes(sel.firstWord, sel.lastWord)
                            val screen = PdfZoomMath.planeToViewport(
                                planePoint(page, geom.toSlot(Offset(b1.right, b1.bottom))),
                                zoom.value,
                                pan.value,
                                IntSize(viewportWpx, viewportHpx),
                            )
                            IntOffset(
                                screen.x.roundToInt().coerceIn(0, (viewportWpx - 120.dp.roundToPx()).coerceAtLeast(0)),
                                (screen.y + handleClearPx).roundToInt(),
                            )
                        }
                    },
            )
        }

        ScannedPageHint(
            visible = ocrHint,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 120.dp),
        )
    }
}

/**
 * Pinch zoom (in AND out) + pan + long-press selection on the document plane,
 * anchored on the pinch centroid. Runs in the Initial pointer pass so it sees
 * events before the pager/column's scrollable:
 *
 *  - a plain one-finger drag at zoom 1 is never consumed → page turns and
 *    column scrolling work natively;
 *  - while zoomed, movement is consumed and pans the plane;
 *  - a still long-press — at ANY zoom — starts word selection on the page
 *    under the finger, and the following drag extends it word by word.
 */
private fun Modifier.pdfPlaneGestures(
    zoom: MutableState<Float>,
    pan: MutableState<Offset>,
    driver: PdfSelectionDriver?,
): Modifier = pointerInput(driver) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val downPos = down.position

        // A press on a selection handle belongs to the handle: hand it over
        // untouched and opt out of this gesture entirely. Without this, the
        // zoom claim below (this Initial pass runs before the handle's Main
        // pass) would swallow handle drags while zoomed, and a still finger
        // on a handle would fire a fresh long-press under it.
        if (driver?.isOnHandle(downPos) == true) return@awaitEachGesture

        val slop = viewConfiguration.touchSlop
        val zoomed = zoom.value > PDF_MIN_ZOOM + PDF_RESET_EPSILON
        var transforming = zoomed
        var selecting = false

        // ---- phase 1: watch for a long-press before the drag wins ----
        val downTime = System.currentTimeMillis()
        while (!selecting && !transforming) {
            val remaining = viewConfiguration.longPressTimeoutMillis -
                (System.currentTimeMillis() - downTime)
            val event = withTimeoutOrNull(remaining.coerceAtLeast(1)) {
                awaitPointerEvent(PointerEventPass.Initial)
            }
            if (event == null) {
                // Still long-press: try to start a selection.
                if (driver != null && driver.onLongPress(downPos)) selecting = true
                break
            }
            val pressed = event.changes.count { it.pressed }
            if (pressed == 0) {
                // Gesture over: leave the final up UNCONSUMED so tap and
                // double-tap detectors still see it — a quick tap while
                // zoomed must keep toggling the chrome and zooming back out.
                break
            }
            if (zoomed) {
                // Claim everything while zoomed so the column never scrolls,
                // but still honour a still long-press for selection.
                event.changes.forEach { it.consume() }
            }
            if (pressed > 1) {
                transforming = true
                break
            }
            val change = event.changes.firstOrNull { it.pressed } ?: continue
            if ((change.position - downPos).getDistance() > slop) {
                if (zoomed) transforming = true
                break
            }
        }

        // ---- phase 2: whichever claim won owns the rest of the gesture ----
        if (!selecting && !transforming) return@awaitEachGesture
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.count { it.pressed }
            if (pressed == 0) {
                // A finished selection gesture is NOT a tap: swallow the
                // release so the tap detector cannot read it as "tap
                // outside" and wipe the selection the finger just placed.
                // Paths that never claimed the pointer (phase 1) still leave
                // the up unconsumed, so taps and double-taps keep working.
                if (selecting) event.changes.forEach { it.consume() }
                break
            }
            event.changes.forEach { it.consume() }
            if (selecting) {
                if (pressed > 1) {
                    // A second finger landed mid-drag: the user is pinching,
                    // not extending. Hand the gesture to the zoom path so
                    // pinch and selection never fight over one pointer.
                    selecting = false
                    transforming = true
                } else {
                    val pos = event.changes.firstOrNull { it.pressed }?.position ?: continue
                    driver?.onExtend(pos)
                    continue
                }
            }
            val zoomChange = event.calculateZoom()
            val panChange = event.calculatePan()
            val oldScale = zoom.value
            val newScale = PdfZoomMath.stepZoom(oldScale, zoomChange, PDF_MIN_ZOOM, PDF_MAX_ZOOM)

            // Fully zoomed out: reset exactly, so scrolling and page
            // navigation resume without a stuck offset.
            if (newScale <= PDF_MIN_ZOOM + PDF_RESET_EPSILON) {
                zoom.value = PDF_MIN_ZOOM
                pan.value = Offset.Zero
            } else {
                // 1. Finger drag in screen space.
                val dragged = pan.value + panChange

                // 2. Re-anchor the zoom around the centroid so what is
                //    under the fingers stays put. The anchor frame is the
                //    viewport — identical for every page of the plane.
                val ratio = newScale / oldScale
                val centroid = event.calculateCentroid(useCurrent = false)
                val anchor = centroid - Offset(size.width / 2f, size.height / 2f)

                // 3. Keep the plane covering the viewport while zoomed.
                val maxX = size.width * (newScale - 1f) / 2f
                val maxY = size.height * (newScale - 1f) / 2f
                pan.value = PdfZoomMath.clampPan(
                    PdfZoomMath.anchoredPan(dragged, anchor, ratio),
                    maxX, maxY,
                )
                zoom.value = newScale
            }
        }
    }
}

/** Tap toggles the chrome (or clears a selection); double-tap zooms. */
private fun Modifier.pdfTapGesture(
    zoom: MutableState<Float>,
    pan: MutableState<Offset>,
    selection: MutableState<PdfSelection?>,
    onTap: () -> Unit,
): Modifier = pointerInput(Unit) {
    detectTapGestures(
        onTap = {
            if (selection.value != null) selection.value = null else onTap()
        },
        onDoubleTap = { centroid ->
            selection.value = null
            val current = zoom.value
            val target = if (current > 1.05f) PDF_MIN_ZOOM else PDF_DOUBLE_TAP_ZOOM
            if (target <= PDF_MIN_ZOOM + PDF_RESET_EPSILON) {
                zoom.value = PDF_MIN_ZOOM
                pan.value = Offset.Zero
            } else {
                val ratio = target / current
                val anchor = centroid - Offset(size.width / 2f, size.height / 2f)
                val maxX = size.width * (target - 1f) / 2f
                val maxY = size.height * (target - 1f) / 2f
                pan.value = PdfZoomMath.clampPan(
                    PdfZoomMath.anchoredPan(pan.value, anchor, ratio),
                    maxX, maxY,
                )
                zoom.value = target
            }
        },
    )
}

/**
 * A single rendered PDF page: bitmap loading, failure and loading UI, plus
 * the selection overlay — translucent light-blue highlight boxes drawn over
 * the bitmap (as every PDF reader does) and the two handles for fine
 * adjustment. No transform and no pan/zoom gestures here: the document plane
 * above owns them.
 *
 * The view measures its own slot and reports its layout coordinates up to
 * [PdfContent]; the shared [PdfPageGeometry] built from that measurement is
 * what keeps every highlight box and handle tip exactly on the glyphs the
 * text layer describes — at any page size, centring, padding or zoom.
 */
@Composable
private fun PdfPageView(
    reader: PdfReader,
    page: Int,
    targetWidth: Int,
    dark: Boolean,
    aspect: Float? = null,
    selection: PdfSelection? = null,
    onEdgeAdjust: ((Boolean, Offset) -> Unit)? = null,
    onCoords: (LayoutCoordinates?) -> Unit = {},
    planeCoords: () -> LayoutCoordinates? = { null },
) {
    var bitmap by remember(page, targetWidth) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(page) { mutableStateOf(false) }
    var slotSize by remember(page) { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(page, targetWidth) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching { reader.renderPage(page, targetWidth) }.getOrNull()
        }
        if (bitmap == null) failed = true
    }

    DisposableEffect(page) {
        onDispose { onCoords(null) }
    }

    // Horizontal mode: the page owns the viewport. Vertical mode: the page is
    // one item in the column, sized by the document aspect.
    val base = if (aspect == null) {
        Modifier.fillMaxSize()
    } else {
        Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
    }

    Box(
        Modifier
            .onSizeChanged { slotSize = it }
            .onGloballyPositioned { onCoords(it) }
            .then(base),
    ) {
        val bmp = bitmap
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Page ${page + 1}",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.FillWidth,
                colorFilter = if (dark) darkFilter() else null,
            )

            failed -> Text(
                "This page could not be rendered.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.align(Alignment.Center),
            )

            else -> CircularProgressIndicator(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(28.dp)
            )
        }

        val sel = selection
        if (sel != null && sel.pageText.hasText) {
            // The drawn geometry of this page inside the slot: scale and
            // vertical centring exactly as ContentScale.FillWidth draws the
            // bitmap. Highlights and handles are placed through it, so they
            // sit on the real glyphs — never on bitmap-pixel guesses.
            val geometry = remember(slotSize, page) {
                val size = runCatching { reader.pageSize(page) }.getOrNull()
                if (slotSize == IntSize.Zero || size == null || size.first <= 0 || size.second <= 0) {
                    null
                } else {
                    PdfPageGeometry.fitWidth(
                        size.first.toFloat(), size.second.toFloat(),
                        slotSize.width.toFloat(), slotSize.height.toFloat(),
                    )
                }
            }
            if (geometry != null) {
                val rects = remember(sel, geometry) {
                    sel.pageText.lineRects(sel.firstWord, sel.lastWord).map {
                        geometry.toSlotRect(it)
                    }
                }
                Canvas(Modifier.matchParentSize()) {
                    for (rect in rects) {
                        drawRect(SelectionHighlight, topLeft = rect.topLeft, size = rect.size)
                    }
                }
                var edgeBase by remember { mutableStateOf<Offset?>(null) }
                var edgeAccumulated by remember { mutableStateOf(Offset.Zero) }
                // Deliberately NOT keyed by [sel]: every edge adjustment
                // replaces the selection object, and a sel-keyed remember
                // would reset the drag base after the first step — the
                // handle would move once and then freeze for the rest of
                // the drag. onDragStarted clears them instead.
                val startAnchor = geometry.toSlot(sel.startAnchorPagePoint())
                val endAnchor = geometry.toSlot(sel.endAnchorPagePoint())
                // The drag base IS the anchor: the point the user grabs
                // (the bottom corner under the teardrop) is the point that
                // tracks the finger, so the edge never jumps at grab time.
                SelectionHandle(
                    anchor = startAnchor,
                    isStart = true,
                    onDragStarted = {
                        edgeBase = startAnchor
                        edgeAccumulated = Offset.Zero
                    },
                    onDrag = { delta ->
                        val basePos = edgeBase ?: return@SelectionHandle
                        edgeAccumulated += delta
                        onEdgeAdjust?.invoke(true, basePos + edgeAccumulated)
                    },
                    onDragEnded = { edgeBase = null },
                )
                SelectionHandle(
                    anchor = endAnchor,
                    isStart = false,
                    onDragStarted = {
                        edgeBase = endAnchor
                        edgeAccumulated = Offset.Zero
                    },
                    onDrag = { delta ->
                        val basePos = edgeBase ?: return@SelectionHandle
                        edgeAccumulated += delta
                        onEdgeAdjust?.invoke(false, basePos + edgeAccumulated)
                    },
                    onDragEnded = { edgeBase = null },
                )
            }
        }
    }
}

/** Shared decoder for EPUB inline images, sampled to keep memory bounded. */
fun decodeSampledBitmap(bytes: ByteArray, maxDim: Int): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
    return bitmap.asImageBitmap()
}
