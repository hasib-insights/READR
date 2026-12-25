package com.readr.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** Soft sage highlight behind the paragraph the user long-pressed. */
private val SelectionHighlight = Color(0x2E7A9B76)
private val SelectionBarBg = Color(0xE61C1A17)
private val SelectionBarFg = Color(0xFFD8CFBC)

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

/**
 * The unified text reader for EPUB, DOCX and TXT: paper background with grain,
 * adjustable typography and margins, chapter navigation and lazy block loading
 * (TXT streams paragraphs from disk on demand).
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

    // Long-press selection: one paragraph at a time, never triggered by
    // scrolling. The selection bar offers Copy, Translate and Highlight.
    var selectedBlock by remember { mutableStateOf<Int?>(null) }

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

        if (mode == ReadingMode.VERTICAL) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { onToggleChrome() }) },
            contentPadding = PaddingValues(
                start = margin, end = margin, top = 72.dp, bottom = 140.dp,
            ),
        ) {
            items(count = document.totalBlocks, key = { it }) { index ->
                val (chapter, blockIndex) = locateBlock(cumStarts, index)
                val block = document.chapters[chapter].blockAt(blockIndex)
                BlockItem(
                    block = block,
                    font = font,
                    fontSize = prefs.fontSizeSp,
                    lineHeight = lineHeight,
                    textColor = textColor,
                    isSelected = index == selectedBlock,
                    onLongPress = {
                        selectedBlock = if (selectedBlock == index) null else index
                    },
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
                        selectedBlock = selectedBlock,
                        onLongPress = { index ->
                            selectedBlock = if (selectedBlock == index) null else index
                        },
                        imageLoader = { src -> vm.loadImageBytes(src) },
                        onTap = onToggleChrome,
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

        AnimatedVisibility(
            visible = selectedBlock != null,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 128.dp),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            val selected = selectedBlock
            if (selected != null) {
                val (chapter, blockIndex) = locateBlock(cumStarts, selected)
                val selectedText = runCatching {
                    document.chapters[chapter].blockAt(blockIndex).plainText()
                }.getOrDefault("")
                SelectionBar(
                    onCopy = {
                        clipboard.setText(AnnotatedString(selectedText))
                        selectedBlock = null
                    },
                    onTranslate = {
                        if (selectedText.isNotBlank()) onTranslate(selectedText)
                        selectedBlock = null
                    },
                    onHighlight = {
                        vm.toggleTextBookmark(chapter, blockIndex, selectedText)
                        selectedBlock = null
                    },
                    onClose = { selectedBlock = null },
                )
            }
        }
    }
}

@Composable
private fun BlockItem(
    block: TextBlock,
    font: FontFamily,
    fontSize: Int,
    lineHeight: TextUnit,
    textColor: Color,
    imageLoader: (String) -> ByteArray?,
    isSelected: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // Long-press selects a paragraph (Copy / Translate / Highlight); the tap
    // itself is left unconsumed so the chrome toggle keeps working.
    val pressable = if (onLongPress != null) {
        modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) }
    } else {
        modifier
    }
    val selectable = if (isSelected) {
        pressable.background(SelectionHighlight, RoundedCornerShape(6.dp))
    } else {
        pressable
    }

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
            if (block.headingLevel > 0) {
                val headingScale = when (block.headingLevel) {
                    1 -> 1.62f
                    2 -> 1.42f
                    3 -> 1.26f
                    4 -> 1.15f
                    else -> 1.05f
                }
                Text(
                    text = buildAnnotated(block.spans),
                    color = textColor,
                    fontFamily = FontFamily.Serif,
                    fontSize = (fontSize * headingScale).sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = (fontSize * headingScale * 1.25f).sp,
                    modifier = selectable.padding(top = 12.dp, bottom = 2.dp),
                )
            } else if (block.spans.all { it.text.isBlank() }) {
                // Blank line between paragraphs
                Box(modifier = modifier.height((fontSize / 2).dp))
            } else if (block.isListItem) {
                Row(modifier = selectable, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("•", color = textColor, fontSize = fontSize.sp, fontFamily = font)
                    Text(
                        text = buildAnnotated(block.spans),
                        color = textColor,
                        fontSize = fontSize.sp,
                        lineHeight = lineHeight,
                        fontFamily = font,
                    )
                }
            } else {
                Text(
                    text = buildAnnotated(block.spans),
                    color = textColor,
                    fontSize = fontSize.sp,
                    lineHeight = lineHeight,
                    fontFamily = font,
                    modifier = selectable,
                )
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
    selectedBlock: Int?,
    onLongPress: (Int) -> Unit,
    imageLoader: (String) -> ByteArray?,
    onTap: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
            .padding(start = margin, end = margin, top = 72.dp, bottom = 140.dp),
    ) {
        blockIndices.forEach { index ->
            val (chapter, blockIndex) = locateBlock(cumStarts, index)
            val block = document.chapters[chapter].blockAt(blockIndex)
            BlockItem(
                block = block,
                font = font,
                fontSize = fontSize,
                lineHeight = lineHeight,
                textColor = textColor,
                isSelected = index == selectedBlock,
                onLongPress = { onLongPress(index) },
                imageLoader = imageLoader,
                modifier = Modifier.padding(bottom = if (block is TextBlock.Paragraph) 10.dp else 12.dp),
            )
        }
    }
}

/** The small floating menu shown after a paragraph is long-pressed. */
@Composable
private fun SelectionBar(
    onCopy: () -> Unit,
    onTranslate: () -> Unit,
    onHighlight: () -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = SelectionBarBg,
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SelectionAction(Icons.Filled.ContentCopy, "Copy", onCopy)
            SelectionAction(Icons.Filled.Translate, "Translate", onTranslate)
            SelectionAction(Icons.Filled.BookmarkBorder, "Highlight", onHighlight)
            IconButton(onClick = onClose) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Close selection menu",
                    tint = SelectionBarFg,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SelectionAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = SelectionBarFg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = SelectionBarFg, style = MaterialTheme.typography.labelLarge)
    }
}
