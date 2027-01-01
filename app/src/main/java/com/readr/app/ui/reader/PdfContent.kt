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

        fun pageUnder(planePos: Offset): Int = when (mode) {
            ReadingMode.HORIZONTAL -> pagerState.currentPage
            else -> listState.layoutInfo.visibleItemsInfo
                .firstOrNull { planePos.y >= it.offset && planePos.y <= it.offset + it.size }
                ?.index ?: -1
        }

        fun pageOrigin(page: Int): Float = when (mode) {
            ReadingMode.HORIZONTAL -> 0f
            else -> listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == page }?.offset?.toFloat() ?: 0f
        }

        fun scaleOf(page: Int): Float =
            targetWidth / content.reader.pageSize(page).first.toFloat()

        val driver = remember(content, mode, targetWidth) {
            object : PdfSelectionDriver {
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
                    val local = Offset(planePos.x, planePos.y - pageOrigin(page))
                    val scale = scaleOf(page)
                    val x = local.x / scale
                    val y = local.y / scale
                    val w = pt.wordAt(x, y).takeIf { it >= 0 } ?: pt.nearestWord(x, y)
                    if (w < 0) return false
                    selection.value = PdfSelection(pt, w, w)
                    return true
                }

                override fun onExtend(planePos: Offset) {
                    val sel = selection.value ?: return
                    val page = sel.pageText.page
                    val local = Offset(planePos.x, planePos.y - pageOrigin(page))
                    val scale = scaleOf(page)
                    val x = local.x / scale
                    val y = local.y / scale
                    val w = sel.pageText.wordAt(x, y).takeIf { it >= 0 }
                        ?: sel.pageText.nearestWord(x, y)
                    if (w < 0) return
                    // The anchor is where the long-press landed; drag grows or
                    // shrinks the range from there.
                    val anchor = min(sel.firstWord, sel.lastWord)
                    selection.value = PdfSelection(sel.pageText, minOf(anchor, w), maxOf(anchor, w))
                }

                override fun onEdge(pageText: PdfPageText, isStart: Boolean, pagePoint: Offset) {
                    val sel = selection.value ?: return
                    val scale = scaleOf(pageText.page)
                    val x = pagePoint.x / scale
                    val y = pagePoint.y / scale
                    val w = pageText.wordAt(x, y).takeIf { it >= 0 }
                        ?: pageText.nearestWord(x, y)
                    if (w < 0) return
                    selection.value = if (isStart) {
                        PdfSelection(pageText, minOf(w, sel.lastWord), sel.lastWord)
                    } else {
                        PdfSelection(pageText, sel.firstWord, maxOf(w, sel.firstWord))
                    }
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
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom.value
                    scaleY = zoom.value
                    translationX = pan.value.x
                    translationY = pan.value.y
                }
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
            SelectionToolbar(
                onCopy = ::copySelection,
                onTranslate = ::translateSelection,
                modifier = Modifier
                    .onSizeChanged { toolbarSize.value = it }
                    .offset {
                        val page = sel.pageText.page
                        val scale = scaleOf(page)
                        val origin = pageOrigin(page)
                        val (b0, b1) = sel.pageText.endBoxes(sel.firstWord, sel.lastWord)
                        val centre = Offset(viewportWpx / 2f, viewportHpx / 2f)
                        fun toScreen(pagePoint: Offset): Offset {
                            val plane = Offset(pagePoint.x * scale, pagePoint.y * scale + origin)
                            return Offset(
                                pan.value.x + centre.x + zoom.value * (plane.x - centre.x),
                                pan.value.y + centre.y + zoom.value * (plane.y - centre.y),
                            )
                        }
                        val topAnchor = toScreen(Offset(b0.left, b0.top))
                        val bottomAnchor = toScreen(Offset(b1.right, b1.bottom))
                        val aboveY = topAnchor.y - toolbarSize.value.height - margin
                        val y = if (aboveY >= margin) aboveY else bottomAnchor.y + margin
                        val x = topAnchor.x.coerceIn(
                            margin,
                            (viewportWpx - toolbarSize.value.width - margin).coerceAtLeast(margin),
                        )
                        IntOffset(x.roundToInt(), y.roundToInt())
                    },
            )
            CopiedPill(
                visible = copiedFlash,
                modifier = Modifier
                    .offset {
                        val page = sel.pageText.page
                        val scale = scaleOf(page)
                        val origin = pageOrigin(page)
                        val (b0, b1) = sel.pageText.endBoxes(sel.firstWord, sel.lastWord)
                        val centre = Offset(viewportWpx / 2f, viewportHpx / 2f)
                        val plane = Offset(b1.right * scale, b1.bottom * scale + origin)
                        val sx = pan.value.x + centre.x + zoom.value * (plane.x - centre.x)
                        val sy = pan.value.y + centre.y + zoom.value * (plane.y - centre.y)
                        IntOffset(
                            sx.roundToInt().coerceIn(0, (viewportWpx - 120.dp.roundToPx()).coerceAtLeast(0)),
                            (sy + 12.dp.roundToPx()).roundToInt(),
                        )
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
                val pos = event.changes.firstOrNull { it.pressed }?.position ?: continue
                driver?.onExtend(pos)
                continue
            }
            if (pressed > 1) transforming = true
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
 * the selection overlay — translucent sage highlight boxes drawn over the
 * bitmap (as every PDF reader does) and the two sage handles for fine
 * adjustment. No transform and no pan/zoom gestures here: the document plane
 * above owns them.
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
) {
    var bitmap by remember(page, targetWidth) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(page) { mutableStateOf(false) }

    LaunchedEffect(page, targetWidth) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching { reader.renderPage(page, targetWidth) }.getOrNull()
        }
        if (bitmap == null) failed = true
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

    Box(base) {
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
            val scale = targetWidth / reader.pageSize(page).first.toFloat()
            val rects = remember(sel, scale) {
                sel.pageText.lineRects(sel.firstWord, sel.lastWord).map {
                    Rect(it.left * scale, it.top * scale, it.right * scale, it.bottom * scale)
                }
            }
            val (b0, b1) = remember(sel, scale) { sel.pageText.endBoxes(sel.firstWord, sel.lastWord) }
            Canvas(Modifier.matchParentSize()) {
                for (rect in rects) {
                    drawRect(SelectionHighlight, topLeft = rect.topLeft, size = rect.size)
                }
            }
            var edgeBase by remember(sel) { mutableStateOf<Offset?>(null) }
            var edgeAccumulated by remember(sel) { mutableStateOf(Offset.Zero) }
            SelectionHandle(
                anchor = Offset(b0.left * scale, b0.top * scale),
                isStart = true,
                onDragStarted = {
                    edgeBase = Offset(b0.left * scale, (b0.top + b0.bottom) / 2f * scale)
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
                anchor = Offset(b1.right * scale, b1.top * scale),
                isStart = false,
                onDragStarted = {
                    edgeBase = Offset(b1.right * scale, (b1.top + b1.bottom) / 2f * scale)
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
