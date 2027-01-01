package com.readr.app.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.readr.app.domain.model.ReaderFont
import com.readr.app.domain.model.ReadingMode
import com.readr.app.domain.model.ReadingPrefs
import com.readr.app.domain.model.StyledSpan
import com.readr.app.domain.model.TextBlock
import com.readr.app.domain.model.TextDocument
import com.readr.app.domain.model.plainText
import com.readr.app.ui.reader.selection.SelectionMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

fun fontFamilyOf(font: ReaderFont): FontFamily = when (font) {
    ReaderFont.SERIF -> FontFamily.Serif
    ReaderFont.SANS -> FontFamily.SansSerif
    ReaderFont.MONO -> FontFamily.Monospace
    ReaderFont.DEFAULT -> FontFamily.Default
}

/** Maps a flat block index to (chapterIndex, blockIndex) using chapter start offsets. */
fun locateBlock(cumStarts: IntArray, index: Int): Pair<Int, Int> {
    if (cumStarts.isEmpty()) return 0 to index
    var chapter = 0
    for (i in cumStarts.indices) {
        if (index >= cumStarts[i]) chapter = i else break
    }
    return chapter to (index - cumStarts[chapter])
}

fun buildAnnotated(spans: List<StyledSpan>): AnnotatedString = buildAnnotatedString {
    for (span in spans) {
        withStyle(
            SpanStyle(
                fontWeight = if (span.bold) FontWeight.Bold else null,
                fontStyle = if (span.italic) FontStyle.Italic else null,
                textDecoration = if (span.underline) TextDecoration.Underline else null,
            )
        ) { append(span.text) }
    }
}

/** The block text with the selected character range highlighted underneath. */
private fun buildAnnotatedSelected(spans: List<StyledSpan>, range: IntRange?): AnnotatedString {
    val base = buildAnnotated(spans)
    if (range == null || range.isEmpty()) return base
    val end = (range.last + 1).coerceAtMost(base.length)
    if (range.first >= end) return base
    return buildAnnotatedString {
        append(base)
        addStyle(SpanStyle(background = SelectionHighlight), range.first, end)
    }
}

/** Character-level selection inside one text block. */
internal data class BlockSelection(val blockIndex: Int, val start: Int, val end: Int) {
    val range: IntRange get() = SelectionMath.normalize(start, end)
}

/**
 * The unified text reader for EPUB, DOCX and TXT: paper background with grain,
 * adjustable typography and margins, chapter navigation and lazy block loading
 * (TXT streams paragraphs from disk on demand).
 *
 * Text selection: long-press selects the word under the finger, dragging
 * extends it across lines, the two blue handles fine-tune the edges — in
 * both reading modes. The selection survives its own release and stays put
 * while the toolbar is used; it clears only on a genuine tap outside the
 * selection, a page turn or an explicit Copy/Translate hand-off. Plain
 * drags still scroll/turn pages, quick taps still toggle the chrome.
 */
@Composable
fun TextContent(
    vm: ReaderViewModel,
    content: ReaderContent.Text,
    prefs: ReadingPrefs,
    mode: ReadingMode,
    listState: LazyListState,
    pagerState: PagerState,
    pagesState: MutableState<TextPages?>,
    textColor: Color,
    onToggleChrome: () -> Unit,
    onTranslate: (String) -> Unit,
) {
    val document = content.document
    val cumStarts = remember(document) {
        IntArray(document.chapters.size).also { starts ->
            var acc = 0
            for (i in document.chapters.indices) {
                starts[i] = acc
                acc += document.chapters[i].blockCount
            }
        }
    }
    val font = fontFamilyOf(prefs.font)
    val fontSize = prefs.fontSizeSp.sp
    val lineHeight = (prefs.fontSizeSp * prefs.lineSpacing).sp
    val margin = prefs.marginDp.dp
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    // Character selection: one block at a time, started by long-press. Tap
    // clears it (and otherwise toggles the chrome, as before).
    var selection by remember { mutableStateOf<BlockSelection?>(null) }
    var copiedFlash by remember { mutableStateOf(false) }

    fun selectedText(): String {
        val sel = selection ?: return ""
        val (chapter, blockIndex) = locateBlock(cumStarts, sel.blockIndex)
        val block = document.chapters.getOrNull(chapter)?.blockAt(blockIndex) ?: return ""
        val text = runCatching { block.plainText() }.getOrDefault("")
        val range = sel.range
        return runCatching { text.substring(range.first, (range.last + 1).coerceAtMost(text.length)) }
            .getOrDefault("")
    }

    fun clearSelection() {
        selection = null
    }

    // Clear the selection when the reading context moves under it.
    LaunchedEffect(mode) { selection = null }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.collect { clearSelection() }
    }

    fun copySelection() {
        val text = selectedText()
        if (text.isNotEmpty()) {
            clipboard.setText(AnnotatedString(text))
            copiedFlash = true
            scope.launch {
                delay(1200)
                copiedFlash = false
            }
        }
    }

    fun translateSelection() {
        val text = selectedText()
        clearSelection()
        if (text.isNotBlank()) onTranslate(text)
    }

    // Resume the saved position once, on first open only (vertical restores
    // the list, horizontal restores the pager when pages finish building).
    var resumed by remember(document) { mutableStateOf(false) }
    LaunchedEffect(content) {
        if (resumed) return@LaunchedEffect
        resumed = true
        if (mode == ReadingMode.VERTICAL) {
            val target = cumStarts[content.initialChapter] + content.initialParagraph
            if (target > 0 && target < document.totalBlocks) {
                listState.scrollToItem(target)
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val measurer = rememberTextMeasurer()
        // Layout identity: pages rebuild when anything that changes text
        // metrics moves (font, size, spacing, margins, viewport).
        val layoutKey = "${prefs.font}|${prefs.fontSizeSp}|${prefs.lineSpacing}|" +
            "${prefs.marginDp}|${constraints.maxWidth}x${constraints.maxHeight}"

        // ---- horizontal-mode page building ----
        // Measured with the same typography the reader renders, in chunks, so
        // even large books paginate without blocking the UI. A rebuild keeps
        // the reading position; the first build restores the saved one.
        LaunchedEffect(document, layoutKey, mode) {
            if (mode == ReadingMode.VERTICAL) return@LaunchedEffect
            val topPx = with(density) { 72.dp.toPx() }
            val bottomPx = with(density) { 140.dp.toPx() }
            val horizontalPx = with(density) { (prefs.marginDp * 2).dp.toPx() }
            val previous = pagesState.value
            val result = buildTextPages(
                document = document,
                measurer = measurer,
                usableWidthPx = (constraints.maxWidth - horizontalPx).toInt().coerceAtLeast(1),
                pageHeightPx = (constraints.maxHeight - topPx - bottomPx).toInt().coerceAtLeast(1),
                density = density,
                font = font,
                fontSizeSp = prefs.fontSizeSp,
                lineHeightSp = lineHeight,
            )
            val wasShowing = previous != null
            pagesState.value = result
            if (wasShowing) {
                val block = previous.firstBlockOf(pagerState.currentPage)
                pagerState.scrollToPage(result.pageOf(block))
            } else {
                // First build: carry over the vertical position if there is
                // one (mid-read mode switch), else restore the saved position.
                val fromList = listState.firstVisibleItemIndex
                val target = if (fromList > 0) {
                    fromList
                } else {
                    cumStarts[content.initialChapter] + content.initialParagraph
                }
                if (target > 0 && target < document.totalBlocks) {
                    pagerState.scrollToPage(result.pageOf(target))
                }
            }
        }

        // Persist the reading position while scrolling (vertical only — an
        // unattached list state would save block 0 over the real position).
        LaunchedEffect(listState, mode) {
            if (mode != ReadingMode.VERTICAL) return@LaunchedEffect
            snapshotFlow { listState.firstVisibleItemIndex }
                .distinctUntilChanged()
                .collectLatest { index ->
                    delay(500)
                    val (chapter, block) = locateBlock(cumStarts, index)
                    vm.saveTextPosition(chapter, block)
                }
        }

        val tapWhenSelected = {
            if (selection != null) clearSelection() else onToggleChrome()
        }
        val selectionCallbacks = SelectionCallbacks(
            start = { index, range -> selection = BlockSelection(index, range.first, range.last) },
            extend = { index, offset ->
                val sel = selection
                if (sel != null && sel.blockIndex == index) {
                    selection = BlockSelection(index, sel.start, offset)
                }
            },
            edge = { index, isStart, offset ->
                val sel = selection
                if (sel != null && sel.blockIndex == index) {
                    selection = if (isStart) BlockSelection(index, offset, sel.end)
                    else BlockSelection(index, sel.start, offset)
                }
            },
        )

        if (mode == ReadingMode.VERTICAL) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .readerTap(tapWhenSelected),
            contentPadding = PaddingValues(
                start = margin, end = margin, top = 72.dp, bottom = 140.dp,
            ),
        ) {
            items(count = document.totalBlocks, key = { it }) { index ->
                val (chapter, blockIndex) = locateBlock(cumStarts, index)
                val block = document.chapters[chapter].blockAt(blockIndex)
                BlockItem(
                    block = block,
                    index = index,
                    font = font,
                    fontSize = prefs.fontSizeSp,
                    lineHeight = lineHeight,
                    textColor = textColor,
                    selectionRange = selection?.takeIf { it.blockIndex == index }?.range,
                    callbacks = selectionCallbacks,
                    onCopy = ::copySelection,
                    onTranslate = ::translateSelection,
                    showCopied = copiedFlash,
                    imageLoader = { src -> vm.loadImageBytes(src) },
                    modifier = Modifier.padding(bottom = if (block is TextBlock.Paragraph) 10.dp else 12.dp),
                )
            }
        }
        } else {
            // Horizontal mode: page-by-page pager over the measured pages.
            val pages = pagesState.value
            if (pages == null) {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
            } else {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    pageSpacing = 12.dp,
                    key = { it },
                ) { pageIndex ->
                    TextPageView(
                        document = document,
                        blockIndices = pages.pages[pageIndex],
                        cumStarts = cumStarts,
                        font = font,
                        fontSize = prefs.fontSizeSp,
                        lineHeight = lineHeight,
                        margin = margin,
                        textColor = textColor,
                        selection = selection,
                        callbacks = selectionCallbacks,
                        onCopy = ::copySelection,
                        onTranslate = ::translateSelection,
                            showCopied = copiedFlash,
                        imageLoader = { src -> vm.loadImageBytes(src) },
                        onTap = tapWhenSelected,
                    )
                }
            }

            // Persist the reading position as pages turn (horizontal mode).
            LaunchedEffect(pagerState) {
                snapshotFlow { pagerState.currentPage }
                    .distinctUntilChanged()
                    .collectLatest { page ->
                        delay(500)
                        val ps = pagesState.value ?: return@collectLatest
                        val block = ps.firstBlockOf(page)
                        val (chapter, blockIndex) = locateBlock(cumStarts, block)
                        vm.saveTextPosition(chapter, blockIndex)
                    }
            }
        }
    }
}

/** Position→selection wiring passed down to the rendering blocks. */
private data class SelectionCallbacks(
    val start: (Int, IntRange) -> Unit,
    val extend: (Int, Int) -> Unit,
    val edge: (Int, Boolean, Int) -> Unit,
)

/**
 * Tap-only gesture for the reading surface, selection-aware. A quick, still,
 * unconsumed tap fires [onTap]; everything else never counts as a tap:
 *
 *  - scrolls and drags (movement beyond touch slop, or consumed changes),
 *  - taps on controls (toolbar buttons consume the release themselves),
 *  - multi-touch,
 *  — and above all the release after a long-press: it lasts longer than the
 *    system long-press timeout, so the selection the finger just placed
 *    survives lifting the finger. Plain detectTapGestures reads that same
 *    release as a tap and instantly cleared the word the user selected.
 */
private fun Modifier.readerTap(onTap: () -> Unit): Modifier = pointerInput(onTap) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val downTime = System.currentTimeMillis()
        val slop = viewConfiguration.touchSlop
        var isTap = true
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.any { it.isConsumed }) isTap = false
            if (event.changes.count { it.pressed } > 1) isTap = false
            if (event.changes.none { it.pressed }) break
            val change = event.changes.first { it.pressed }
            if ((change.position - down.position).getDistance() > slop) isTap = false
        }
        val quick = System.currentTimeMillis() - downTime < viewConfiguration.longPressTimeoutMillis
        if (isTap && quick) onTap()
    }
}

@Composable
private fun BlockItem(
    block: TextBlock,
    index: Int,
    font: FontFamily,
    fontSize: Int,
    lineHeight: TextUnit,
    textColor: Color,
    selectionRange: IntRange?,
    callbacks: SelectionCallbacks,
    onCopy: () -> Unit,
    onTranslate: () -> Unit,
    showCopied: Boolean,
    imageLoader: (String) -> ByteArray?,
    modifier: Modifier = Modifier,
) {
    when (block) {
        is TextBlock.Paragraph -> {
            if (block.imageSource != null) {
                EpubImage(
                    loader = imageLoader,
                    source = block.imageSource!!,
                    modifier = modifier.fillMaxWidth(),
                )
                return
            }
            val plain = remember(block) { block.plainText() }
            val annotated = remember(block, selectionRange) {
                buildAnnotatedSelected(block.spans, selectionRange)
            }
            val selectable = selectionRange != null
            when {
                block.headingLevel > 0 -> {
                    val headingScale = when (block.headingLevel) {
                        1 -> 1.62f
                        2 -> 1.42f
                        3 -> 1.26f
                        4 -> 1.15f
                        else -> 1.05f
                    }
                    SelectableText(
                        annotated = annotated,
                        plain = plain,
                        color = textColor,
                        fontFamily = FontFamily.Serif,
                        fontSize = fontSize * headingScale,
                        lineHeight = (fontSize * headingScale * 1.25f).sp,
                        index = index,
                        selectionRange = selectionRange,
                        callbacks = callbacks,
                        onCopy = onCopy,
                        onTranslate = onTranslate,
                        showCopied = showCopied && selectable,
                        fontWeight = FontWeight.SemiBold,
                        topPadding = 12,
                        bottomPadding = 2,
                        modifier = modifier,
                    )
                }

                block.spans.all { it.text.isBlank() } -> {
                    // Blank line between paragraphs
                    Box(modifier = modifier.height((fontSize / 2).dp))
                }

                block.isListItem -> {
                    Row(
                        modifier = modifier,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("•", color = textColor, fontSize = fontSize.sp, fontFamily = font)
                        SelectableText(
                            annotated = annotated,
                            plain = plain,
                            color = textColor,
                            fontFamily = font,
                            fontSize = fontSize.toFloat(),
                            lineHeight = lineHeight,
                            index = index,
                            selectionRange = selectionRange,
                            callbacks = callbacks,
                            onCopy = onCopy,
                            onTranslate = onTranslate,
                                showCopied = showCopied && selectable,
                            fontWeight = null,
                            topPadding = 0,
                            bottomPadding = 0,
                            modifier = Modifier,
                        )
                    }
                }

                else -> {
                    SelectableText(
                        annotated = annotated,
                        plain = plain,
                        color = textColor,
                        fontFamily = font,
                        fontSize = fontSize.toFloat(),
                        lineHeight = lineHeight,
                        index = index,
                        selectionRange = selectionRange,
                        callbacks = callbacks,
                        onCopy = onCopy,
                        onTranslate = onTranslate,
                        showCopied = showCopied && selectable,
                        fontWeight = null,
                        topPadding = 0,
                        bottomPadding = 0,
                        modifier = modifier,
                    )
                }
            }
        }

        is TextBlock.Table -> {
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, textColor.copy(alpha = 0.3f)),
                color = Color.Transparent,
            ) {
                Column(Modifier.padding(4.dp)) {
                    for (row in block.rows) {
                        Row {
                            for (cell in row) {
                                Text(
                                    cell,
                                    color = textColor,
                                    fontSize = (fontSize * 0.9f).sp,
                                    fontFamily = font,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * One selectable run of text: the highlight canvas sits behind the glyphs,
 * long-press starts a word selection, dragging extends it, the two handles
 * fine-tune the edges, and the toolbar floats right below the selection.
 */
@Composable
private fun SelectableText(
    annotated: AnnotatedString,
    plain: String,
    color: Color,
    fontFamily: FontFamily,
    fontSize: Float,
    lineHeight: TextUnit,
    index: Int,
    selectionRange: IntRange?,
    callbacks: SelectionCallbacks,
    onCopy: () -> Unit,
    onTranslate: () -> Unit,
    showCopied: Boolean,
    fontWeight: FontWeight?,
    topPadding: Int,
    bottomPadding: Int,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    Box(modifier) {
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        var dragBase by remember { mutableStateOf<Offset?>(null) }
        var dragAccumulated by remember { mutableStateOf(Offset.Zero) }

        Canvas(Modifier.matchParentSize()) {
            val l = layout ?: return@Canvas
            val range = selectionRange ?: return@Canvas
            for (rect in SelectionMath.lineRects(l, range)) {
                drawRect(SelectionHighlight, topLeft = rect.topLeft, size = rect.size)
            }
        }

        val gesture = Modifier
            .padding(top = topPadding.dp, bottom = bottomPadding.dp)
            .pointerInput(index) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { pos ->
                        val l = layout ?: return@detectDragGesturesAfterLongPress
                        val off = l.getOffsetForPosition(pos)
                        val word = SelectionMath.wordRangeNearest(plain, off) ?: return@detectDragGesturesAfterLongPress
                        callbacks.start(index, word)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val l = layout ?: return@detectDragGesturesAfterLongPress
                        val sel = selectionRange ?: return@detectDragGesturesAfterLongPress
                        val off = l.getOffsetForPosition(change.position)
                        callbacks.extend(index, off)
                    },
                    onDragEnd = { dragBase = null },
                    onDragCancel = { dragBase = null },
                )
            }

        Text(
            text = annotated,
            color = color,
            fontFamily = fontFamily,
            fontSize = fontSize.sp,
            fontWeight = fontWeight,
            lineHeight = lineHeight,
            onTextLayout = { layout = it },
            modifier = Modifier.then(gesture),
        )

        val l = layout
        val range = selectionRange
        if (l != null && range != null) {
            val rects = remember(l, range) { SelectionMath.lineRects(l, range) }
            val firstBox = remember(l, range) { SelectionMath.charBox(l, range.first) }
            val lastBox = remember(l, range) { SelectionMath.charBox(l, range.last) }

            // Both handles hang BELOW the selected text, teardrops pointing
            // up at the bottom corners of the first / last selected
            // character — the standard Android selection look, identical to
            // the PDF reader. The drag base IS the anchor, so the point the
            // user grabs is the point that tracks the finger.
            val startAnchor = Offset(firstBox.left, firstBox.bottom)
            val endAnchor = Offset(lastBox.right, lastBox.bottom)
            SelectionHandle(
                anchor = startAnchor,
                isStart = true,
                onDragStarted = {
                    dragBase = startAnchor
                    dragAccumulated = Offset.Zero
                },
                onDrag = { delta ->
                    val base = dragBase ?: return@SelectionHandle
                    dragAccumulated += delta
                    callbacks.edge(index, true, l.getOffsetForPosition(base + dragAccumulated))
                },
                onDragEnded = { dragBase = null },
            )
            SelectionHandle(
                anchor = endAnchor,
                isStart = false,
                onDragStarted = {
                    dragBase = endAnchor
                    dragAccumulated = Offset.Zero
                },
                onDrag = { delta ->
                    val base = dragBase ?: return@SelectionHandle
                    dragAccumulated += delta
                    callbacks.edge(index, false, l.getOffsetForPosition(base + dragAccumulated))
                },
                onDragEnded = { dragBase = null },
            )

            // The toolbar floats just below the last selected line, clearing
            // the handles that hang under it.
            val padPx = with(density) { 34.dp.toPx() }
            val lastRect = rects.lastOrNull() ?: lastBox
            SelectionToolbar(
                onCopy = onCopy,
                onTranslate = onTranslate,
                modifier = Modifier
                    .offset { IntOffset(0, (lastRect.bottom + padPx).roundToInt()) }
                    .align(Alignment.TopStart),
            )
            CopiedPill(
                visible = showCopied,
                modifier = Modifier
                    .offset { IntOffset(0, (lastRect.bottom + padPx + 52.dp.roundToPx()).roundToInt()) },
            )
        }
    }
}

@Composable
private fun EpubImage(
    loader: (String) -> ByteArray?,
    source: String,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(source) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source) {
        val decoded = withContext(Dispatchers.IO) {
            runCatching { loader(source)?.let { decodeSampledBitmap(it, 1024) } }.getOrNull()
        }
        bitmap = decoded
        if (decoded == null) failed = true
    }
    when {
        bitmap != null -> Image(
            bitmap = bitmap!!,
            contentDescription = null,
            modifier = modifier,
            contentScale = ContentScale.FillWidth,
        )
        failed -> Text(
            "[image]",
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        else -> Box(modifier.height(120.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp))
        }
    }
}

/** One measured page of text in horizontal mode; scrolls internally if the
 *  pagination estimate ran slightly short of the real content height. */
@Composable
private fun TextPageView(
    document: TextDocument,
    blockIndices: List<Int>,
    cumStarts: IntArray,
    font: FontFamily,
    fontSize: Int,
    lineHeight: TextUnit,
    margin: Dp,
    textColor: Color,
    selection: BlockSelection?,
    callbacks: SelectionCallbacks,
    onCopy: () -> Unit,
    onTranslate: () -> Unit,
    showCopied: Boolean,
    imageLoader: (String) -> ByteArray?,
    onTap: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .readerTap(onTap)
            .padding(start = margin, end = margin, top = 72.dp, bottom = 140.dp),
    ) {
        blockIndices.forEach { index ->
            val (chapter, blockIndex) = locateBlock(cumStarts, index)
            val block = document.chapters[chapter].blockAt(blockIndex)
            BlockItem(
                block = block,
                index = index,
                font = font,
                fontSize = fontSize,
                lineHeight = lineHeight,
                textColor = textColor,
                selectionRange = selection?.takeIf { it.blockIndex == index }?.range,
                callbacks = callbacks,
                onCopy = onCopy,
                onTranslate = onTranslate,
                showCopied = showCopied,
                imageLoader = imageLoader,
                modifier = Modifier.padding(bottom = if (block is TextBlock.Paragraph) 10.dp else 12.dp),
            )
        }
    }
}
