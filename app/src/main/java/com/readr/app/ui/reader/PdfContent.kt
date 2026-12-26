package com.readr.app.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.readr.app.domain.model.ReadingMode
import com.readr.app.domain.model.ReadingPrefs
import com.readr.app.engine.pdf.PdfReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
 * PDF reading surface, in either navigation mode:
 *
 *  - **Horizontal**: one page at a time in a pager, swipe to turn.
 *  - **Vertical**: pages stacked in a lazy column, finger drag scrolls, pages
 *    render on demand so a large PDF never loads fully into memory.
 *
 * Zoom is GLOBAL — one scale and one pan transform the whole document plane
 * (the container that holds every page), so all pages zoom together and keep
 * their order, slots and relative positions at every zoom level. The pinch
 * handler runs on the container in the Initial pointer pass: an ancestor sees
 * events before the pager/column, so consuming there pre-empts child
 * scrolling cleanly, while an unconsumed one-finger drag at zoom 1 still
 * reaches the pager/column — which is what keeps page navigation and zoom
 * from ever fighting over the same drag.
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
    onTap: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewportWpx = constraints.maxWidth
        val pageSize = remember(content.reader) { content.reader.firstPageSize }
        val aspect = pageSize.first.toFloat() / pageSize.second.toFloat()
        val targetWidth = if (prefs.pdfFitWidth) {
            (viewportWpx * 1.5f).toInt().coerceIn(600, 2000)
        } else {
            ((constraints.maxHeight * aspect) * 1.5f).toInt().coerceIn(600, 2000)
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
                .pdfPinchPanGesture(zoom, pan)
                .pdfTapGesture(zoom, pan, onTap),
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
                        )
                    }
                }
            }
        }
    }
}

/**
 * Pinch zoom (in AND out) + pan on the document plane, anchored on the pinch
 * centroid. Runs in the Initial pointer pass so a pinch is claimed before the
 * pager/column's scrollable sees it; a plain one-finger drag at zoom 1 is
 * left unconsumed so page navigation keeps working, and while zoomed the
 * sticky `transforming` flag pans instead of scrolling until all fingers
 * lift.
 */
private fun Modifier.pdfPinchPanGesture(
    zoom: MutableState<Float>,
    pan: MutableState<Offset>,
): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var transforming = zoom.value > PDF_MIN_ZOOM + PDF_RESET_EPSILON
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.count { it.pressed }
            if (pressed == 0) break
            val zoomChange = event.calculateZoom()
            val panChange = event.calculatePan()
            if (pressed > 1 || transforming) {
                transforming = true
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
                event.changes.forEach { it.consume() }
            }
        }
    }
}

/** Tap toggles the chrome; double-tap zooms to a comfortable reading level. */
private fun Modifier.pdfTapGesture(
    zoom: MutableState<Float>,
    pan: MutableState<Offset>,
    onTap: () -> Unit,
): Modifier = pointerInput(Unit) {
    detectTapGestures(
        onTap = { onTap() },
        onDoubleTap = { centroid ->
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
 * A single rendered PDF page: bitmap loading, failure and loading UI only.
 * No transform and no gestures — zooming and taps belong to the document
 * plane above, which is what makes zoom identical on every page.
 */
@Composable
private fun PdfPageView(
    reader: PdfReader,
    page: Int,
    targetWidth: Int,
    dark: Boolean,
    aspect: Float? = null,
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
