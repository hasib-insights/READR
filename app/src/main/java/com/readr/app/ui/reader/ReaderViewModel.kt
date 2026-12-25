package com.readr.app.ui.reader

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.readr.app.data.db.BookmarkEntity
import com.readr.app.data.prefs.PreferencesRepository
import com.readr.app.di.AppContainer
import com.readr.app.domain.model.DocumentFormat
import com.readr.app.domain.model.ReadrDocument
import com.readr.app.domain.model.ReadingMode
import com.readr.app.domain.model.ReadingPosition
import com.readr.app.domain.model.ReadingPrefs
import com.readr.app.domain.model.TextDocument
import com.readr.app.engine.docx.DocxEngine
import com.readr.app.engine.epub.EpubEngine
import com.readr.app.engine.epub.EpubImageResolver
import com.readr.app.engine.pdf.PdfReader
import com.readr.app.engine.txt.TxtEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

sealed interface ReaderUiState {
    data object Loading : ReaderUiState
    data class Error(val message: String, val fileMissing: Boolean) : ReaderUiState
    data class Ready(val document: ReadrDocument, val content: ReaderContent) : ReaderUiState
}

sealed interface ReaderContent {
    data class Pdf(
        val reader: PdfReader,
        val pageCount: Int,
        val initialPage: Int,
    ) : ReaderContent

    data class Text(
        val document: TextDocument,
        val initialChapter: Int,
        val initialParagraph: Int,
    ) : ReaderContent
}

/**
 * Reading Room ViewModel: opens documents with the right engine, restores the
 * last reading position, and persists position/progress as the user reads.
 *
 * Lifecycle rules that keep switching between documents stable:
 *  - All opening work (file access, parsing, first render bookkeeping) runs
 *    on [Dispatchers.IO]. Parsing on the main thread froze the UI whenever a
 *    larger document was opened.
 *  - Every closeable resource is registered exactly once and closed exactly
 *    once, in registration order, when the ViewModel is cleared. [cleared]
 *    guards against resources created after clearing (a cancelled-but-still-
 *    running open sequence).
 *  - Text documents that hold file handles (TXT) are owned by this ViewModel
 *    and closed here — never by a shared cache that cannot know whether the
 *    document is still on screen.
 */
class ReaderViewModel(
    private val container: AppContainer,
    private val documentId: Long,
) : ViewModel() {

    private val repo = container.documentRepository
    private val context = container.appContext
    val prefsRepo: PreferencesRepository = container.preferencesRepository

    val readingPrefs = prefsRepo.readingPrefs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ReadingPrefs())

    private val _state = MutableStateFlow<ReaderUiState>(ReaderUiState.Loading)
    val state: StateFlow<ReaderUiState> = _state.asStateFlow()

    val bookmarks: StateFlow<List<BookmarkEntity>> = repo.observeBookmarks(documentId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val closeables = ArrayList<AutoCloseable>()
    @Volatile
    private var cleared = false
    private var imageResolver: EpubImageResolver? = null
    private var textDocument: TextDocument? = null
    private var totalBlocks = 0

    init {
        viewModelScope.launch { open() }
    }

    /** Registers a resource for cleanup; closes it immediately if already cleared. */
    @Synchronized
    private fun register(closeable: AutoCloseable) {
        if (cleared) runCatching { closeable.close() } else closeables.add(closeable)
    }

    private suspend fun open() = withContext(Dispatchers.IO) {
        val doc = repo.get(documentId)
        if (cleared) return@withContext
        if (doc == null) {
            _state.value = ReaderUiState.Error("This document is no longer in the library.", true)
            return@withContext
        }
        repo.markOpened(documentId)
        if (cleared) return@withContext

        _state.value = runCatching {
            when (doc.format) {
                DocumentFormat.PDF -> {
                    val reader = openPdfReader(doc)
                    register(reader)
                    val page = doc.position.page.coerceIn(0, (reader.pageCount - 1).coerceAtLeast(0))
                    ReaderUiState.Ready(doc, ReaderContent.Pdf(reader, reader.pageCount, page))
                }

                DocumentFormat.EPUB -> {
                    val text = textDocumentFor(doc, "epub") { file -> EpubEngine.parse(file).document }
                    imageResolver = EpubImageResolver(sourceFileFor(doc, "epub"))
                        .also { register(it) }
                    openText(doc, text)
                }

                DocumentFormat.DOCX -> {
                    val text = textDocumentFor(doc, "docx") { file -> DocxEngine.parse(file).document }
                    openText(doc, text)
                }

                DocumentFormat.TXT -> {
                    // TXT never enters the shared cache: it holds an open file
                    // handle whose lifetime must follow this reading session.
                    val text = freshTextDocument(doc, "txt") { file -> TxtEngine.parse(file) }
                    register(AutoCloseable { text.close() })
                    openText(doc, text)
                }
            }
        }.getOrElse { e ->
            ReaderUiState.Error(
                readableOpenError(e),
                e is FileNotFoundException || e is SecurityException,
            )
        }
    }

    /** PDF: rendered straight from the SAF descriptor (no copy) or legacy file. */
    private fun openPdfReader(doc: ReadrDocument): PdfReader = if (doc.isSaf) {
        PdfReader(Uri.parse(doc.contentUri), context.contentResolver)
    } else {
        requireLegacyFile(doc).let { PdfReader(it) }
    }

    /**
     * Text document with cache reuse for the in-memory formats (EPUB, DOCX).
     * The parse source is either the legacy private copy or a transient
     * session copy of the SAF document, kept alive until the session ends.
     */
    private suspend fun textDocumentFor(
        doc: ReadrDocument,
        ext: String,
        parse: (File) -> TextDocument,
    ): TextDocument {
        val cacheKey = doc.contentUri ?: doc.filePath
        container.cachedText(cacheKey)?.let { return it }
        val text = freshTextDocument(doc, ext, parse)
        container.putText(cacheKey, text)
        return text
    }

    /** Parses a document, preparing a session working copy for SAF sources. */
    private suspend fun freshTextDocument(
        doc: ReadrDocument,
        ext: String,
        parse: (File) -> TextDocument,
    ): TextDocument = withContext(Dispatchers.IO) {
        val file = sourceFileFor(doc, ext)
        val text = parse(file)
        // The session file backs TXT reads and the EPUB image resolver, so it
        // is deleted only after every registered user of it has been closed
        // (closeables close in registration order; this runs last).
        if (doc.isSaf) register(AutoCloseable { runCatching { file.delete() } })
        text
    }

    /**
     * Returns the file the engines read from. SAF documents are copied once
     * into a session working copy (engines seek inside the file; a stream is
     * not enough) that is deleted when the reading session ends. The original
     * file is never modified and never copied into permanent storage.
     */
    private fun sourceFileFor(doc: ReadrDocument, ext: String): File {
        if (!doc.isSaf) return requireLegacyFile(doc)
        val session = container.sessionFile(documentId, ext)
        if (!session.exists()) {
            context.contentResolver.openInputStream(Uri.parse(doc.contentUri))?.use { input ->
                session.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            } ?: throw FileNotFoundException("Cannot open ${doc.contentUri}")
        }
        return session
    }

    private fun requireLegacyFile(doc: ReadrDocument): File {
        val file = File(doc.filePath)
        if (!file.exists()) throw FileNotFoundException(doc.filePath)
        return file
    }

    private fun readableOpenError(e: Throwable): String = when (e) {
        is SecurityException -> "READR no longer has permission to open this file. Remove it from the library and open it again."
        is FileNotFoundException -> "The file is missing or was moved. You can remove it from the library and open it again."
        else -> "Could not open this document: ${e.message?.take(120) ?: "unknown error"}"
    }

    private fun openText(doc: ReadrDocument, text: TextDocument): ReaderUiState.Ready {
        textDocument = text
        totalBlocks = text.totalBlocks
        val chapter = doc.position.chapterIndex
            .coerceIn(0, (text.chapters.size - 1).coerceAtLeast(0))
        val paragraph = doc.position.paragraphIndex
            .coerceIn(0, (text.chapters.getOrNull(chapter)?.blockCount ?: 1) - 1)
        return ReaderUiState.Ready(doc, ReaderContent.Text(text, chapter, paragraph))
    }

    /** Inline image bytes for EPUB chapters, resolved off the UI thread. */
    fun loadImageBytes(source: String): ByteArray? = runCatching {
        imageResolver?.image(source)
    }.getOrNull()

    fun savePage(page: Int, pageCount: Int) {
        if (cleared) return
        val progress = if (pageCount > 0) (page + 1f) / pageCount else 0f
        viewModelScope.launch {
            repo.saveReadingState(documentId, ReadingPosition(page = page), progress)
        }
    }

    fun saveTextPosition(chapterIndex: Int, paragraphIndex: Int) {
        if (cleared) return
        val doc = textDocument ?: return
        val before = doc.blocksBefore(chapterIndex, paragraphIndex)
        val progress = if (totalBlocks > 0) ((before + paragraphIndex + 1f) / totalBlocks) else 0f
        viewModelScope.launch {
            repo.saveReadingState(
                documentId,
                ReadingPosition(chapterIndex = chapterIndex, paragraphIndex = paragraphIndex),
                progress.coerceIn(0f, 1f),
            )
        }
    }

    fun togglePageBookmark(page: Int) {
        viewModelScope.launch {
            repo.togglePageBookmark(documentId, page, "Page ${page + 1}")
        }
    }

    fun toggleTextBookmark(chapterIndex: Int, paragraphIndex: Int, preview: String) {
        viewModelScope.launch {
            repo.toggleTextBookmark(documentId, chapterIndex, paragraphIndex, preview)
        }
    }

    /** Persists the page navigation mode; every document opens in it. */
    fun setReadingMode(mode: ReadingMode) {
        viewModelScope.launch { prefsRepo.setReadingMode(mode) }
    }

    fun removeDocument(onDone: () -> Unit) {
        viewModelScope.launch {
            repo.remove(documentId)
            onDone()
        }
    }

    @Synchronized
    override fun onCleared() {
        cleared = true
        closeables.forEach { runCatching { it.close() } }
        closeables.clear()
    }
}
