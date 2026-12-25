package com.readr.app.di

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.room.Room
import com.readr.app.data.db.ReadrDatabase
import com.readr.app.data.db.ReadrDatabase.Companion.MIGRATION_1_2
import com.readr.app.data.prefs.PreferencesRepository
import com.readr.app.data.repo.DocumentRepository
import com.readr.app.domain.model.TextDocument
import com.readr.app.domain.update.UpdateManager
import com.readr.app.importer.DocumentImporter
import java.io.File

/**
 * Simple manual dependency container. READR is small enough that a DI
 * framework would be ceremony; everything is created once here.
 */
class AppContainer(val appContext: Context) {

    val database: ReadrDatabase = Room.databaseBuilder(
        appContext, ReadrDatabase::class.java, "readr.db"
    ).addMigrations(MIGRATION_1_2).build()

    val preferencesRepository = PreferencesRepository(appContext)

    /** In-app updater: GitHub Releases check, download and install (1.3.0+). */
    val updateManager = UpdateManager(appContext)

    val documentsDir: File = File(appContext.filesDir, "documents").apply { mkdirs() }
    val coversDir: File = File(appContext.filesDir, "covers").apply { mkdirs() }
    val logsDir: File = File(appContext.filesDir, "logs").apply { mkdirs() }

    /**
     * Working copies for documents read in place through SAF. Only EPUB, DOCX
     * and TXT need one (their engines seek inside the file); PDFs render
     * straight from the content URI with no copy at all. A session copy is
     * created when a document opens and deleted when its reading session
     * ends; leftovers from a crashed process are wiped at startup.
     */
    val sessionDir: File = File(appContext.cacheDir, "sessions").apply { mkdirs() }

    init {
        sessionDir.listFiles()?.forEach { runCatching { it.delete() } }
    }

    fun sessionFile(documentId: Long, ext: String): File =
        File(sessionDir, "doc_$documentId.$ext")

    val documentRepository = DocumentRepository(database, appContext, documentsDir, coversDir)
    val importer = DocumentImporter(appContext, documentRepository, coversDir)

    /**
     * Parsed EPUB/DOCX text documents are kept in memory so reopening is
     * instant. These documents are fully materialised (no open file handles),
     * so eviction only drops the reference — ownership of any handle-holding
     * resource stays with the ReaderViewModel that opened it. TXT documents
     * hold an open RandomAccessFile and are therefore never cached here.
     */
    private val textCache = object : LinkedHashMap<String, TextDocument>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TextDocument>): Boolean =
            size > 4
    }

    @Synchronized
    fun cachedText(path: String): TextDocument? = textCache[path]

    @Synchronized
    fun putText(path: String, doc: TextDocument) {
        textCache[path] = doc
    }

    @Synchronized
    fun evictText(path: String) {
        textCache.remove(path)
    }

    companion object {
        val Local = staticCompositionLocalOf<AppContainer> {
            error("AppContainer not provided")
        }
    }
}
