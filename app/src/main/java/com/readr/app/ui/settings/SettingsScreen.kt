package com.readr.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.readr.app.di.AppContainer
import com.readr.app.domain.model.AppPrefs
import com.readr.app.domain.model.AppThemeMode
import com.readr.app.util.FileUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class StorageInfo(
    val documents: Long = 0,
    val covers: Long = 0,
    val database: Long = 0,
) {
    val total: Long get() = documents + covers + database
}

/**
 * Settings, kept minimal: app appearance, storage and the About/Privacy
 * note. Reading controls live in the reader's settings sheet, where they are
 * used.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val container = AppContainer.Local.current
    val prefsRepo = container.preferencesRepository
    val appPrefs by prefsRepo.appPrefs.collectAsStateWithLifecycle(initialValue = AppPrefs())
    val scope = rememberCoroutineScope()

    val context = LocalContext.current
    var showStorage by remember { mutableStateOf(false) }
    val storage by produceState(StorageInfo(), Unit) {
        value = withContext(Dispatchers.IO) {
            val dbFile = context.getDatabasePath("readr.db")
            StorageInfo(
                documents = FileUtils.directorySize(container.documentsDir),
                covers = FileUtils.directorySize(container.coversDir),
                database = if (dbFile.exists()) dbFile.length() else 0,
            )
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text("Settings", style = MaterialTheme.typography.titleMedium)
        }

        GroupCard("Appearance") {
            Text("App theme", style = MaterialTheme.typography.bodyLarge)
            FlowRow {
                for (mode in AppThemeMode.entries) {
                    FilterChip(
                        selected = appPrefs.appThemeMode == mode,
                        onClick = { scope.launch { prefsRepo.setAppThemeMode(mode) } },
                        label = { Text(mode.label) },
                        modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                    )
                }
            }
        }

        GroupCard("Storage") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("READR uses ${FileUtils.humanSize(storage.total)}", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Covers ${FileUtils.humanSize(storage.covers)} · Database ${FileUtils.humanSize(storage.database)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { showStorage = true }) { Text("Manage") }
            }
        }

        GroupCard("About READR") {
            val version = remember {
                runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrNull() ?: "1.1.0"
            }
            Text("READR $version", style = MaterialTheme.typography.bodyLarge)
            Text(
                "A Better Way to Read.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(
                "READR is fully offline: no login, no ads, no analytics, no tracking and no " +
                    "internet permission. Documents are read in place through Android's file " +
                    "picker — nothing is copied out of your storage or sent anywhere. Only the " +
                    "text you explicitly translate (via your browser) leaves the device, and " +
                    "only when you tap Translate.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text(
                "Open source under the Apache License 2.0. Source code: github.com/hasib-insights/READR",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(60.dp))
    }

    if (showStorage) {
        AlertDialog(
            onDismissRequest = { showStorage = false },
            title = { Text("Manage storage") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Covers: ${FileUtils.humanSize(storage.covers)}")
                    Text("Library database: ${FileUtils.humanSize(storage.database)}")
                    Text(
                        "READR keeps no copies of your documents. Clearing covers frees a " +
                            "little space; covers regenerate automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showStorage = false
                    scope.launch { withContext(Dispatchers.IO) { container.documentRepository.clearCovers() } }
                }) { Text("Clear generated covers") }
            },
            dismissButton = {
                TextButton(onClick = { showStorage = false }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun GroupCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            content()
        }
    }
}
