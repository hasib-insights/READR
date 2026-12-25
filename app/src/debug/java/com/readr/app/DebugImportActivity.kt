package com.readr.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.readr.app.data.db.DocumentEntity
import com.readr.app.di.AppContainer
import com.readr.app.domain.model.DocumentFormat
import com.readr.app.util.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * DEBUG-ONLY test hook (this file lives in the debug source set and never
 * ships in release builds): imports a document by file path onto the shelf.
 *
 * The automated-test emulator image has no DocumentsUI, so adb-driven UI
 * tests use this activity to put files on the shelf exactly as the SAF
 * importer would. The file must already be inside the app's private storage
 * (tests stream it in with `adb exec-in run-as`).
 *
 * Usage:
 *   adb shell am start -n com.readr.app/.DebugImportActivity \
 *       --es path /data/data/com.readr.app/files/imports/sample.pdf
 */
class DebugImportActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent?.getStringExtra("path")
        if (path.isNullOrBlank()) {
            finish()
            return
        }
        val container = AppContainer(this)
        lifecycleScope.launch {
            val src = withContext(Dispatchers.IO) { File(path) }
            if (!src.exists() || !src.canRead()) {
                Toast.makeText(this@DebugImportActivity, "Import failed: cannot read $path", Toast.LENGTH_LONG).show()
                finish()
                return@launch
            }
            val format = withContext(Dispatchers.IO) {
                src.inputStream().use { input ->
                    val header = ByteArray(16)
                    var n = 0
                    while (n < header.size) {
                        val r = input.read(header, n, header.size - n)
                        if (r < 0) break
                        n += r
                    }
                    FileUtils.sniffFormat(header, src.name)
                } ?: DocumentFormat.TXT
            }
            val entity = DocumentEntity(
                title = src.name,
                author = null,
                format = format.name,
                fileName = src.name,
                filePath = src.path,
                contentUri = null,
                coverPath = null,
                sizeBytes = src.length(),
                pageCount = null,
                wordCount = null,
                addedAt = System.currentTimeMillis(),
                lastOpenedAt = null,
            )
            val id = container.documentRepository.insert(entity)
            Toast.makeText(this@DebugImportActivity, "Imported ${src.name} (id=$id)", Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
