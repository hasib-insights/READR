package com.readr.app.domain.model

import java.io.File

/**
 * A document in the user's library.
 */
data class ReadrDocument(
    val id: Long,
    val title: String,
    val author: String?,
    val format: DocumentFormat,
    val filePath: String,
    /** SAF content URI when the document is read in place (no copy). */
    val contentUri: String? = null,
    val coverPath: String?,
    val sizeBytes: Long,
    val pageCount: Int?,
    val wordCount: Long?,
    val addedAt: Long,
    val lastOpenedAt: Long?,
    /** Reading progress in 0..1, computed from pages or paragraph blocks. */
    val progress: Float,
    val favorite: Boolean,
    val position: ReadingPosition,
) {
    /** Documents opened in place keep their bytes in the original file. */
    val isSaf: Boolean get() = contentUri != null

    val fileExists: Boolean get() = !isSaf && File(filePath).exists()

    /** Short human description of the document length, e.g. "248 pages". */
    val lengthLabel: String?
        get() = when (format) {
            DocumentFormat.PDF -> pageCount?.let { "$it pages" }
            else -> wordCount?.let { "≈ ${String.format("%,d", it)} words" }
        }
}
