package com.readr.app.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.readr.app.domain.update.UpdateManager
import com.readr.app.domain.update.UpdateRelease
import com.readr.app.domain.update.UpdateUiState

/**
 * The in-app update prompt. Renders only when the updater has something to
 * say: a newer release, a running download, a verified APK or a failure.
 * Everything uses the shared sage-green Material 3 scheme — no new colors.
 */
@Composable
fun UpdateDialog(state: UpdateUiState, manager: UpdateManager) {
    when (state) {
        is UpdateUiState.Available -> UpdateAvailableDialog(state.release, manager)
        is UpdateUiState.Downloading -> UpdateDownloadingDialog(state, manager)
        is UpdateUiState.ReadyToInstall -> UpdateReadyDialog(state, manager)
        is UpdateUiState.Failed -> UpdateFailedDialog(state, manager)
        UpdateUiState.Checking, UpdateUiState.Idle -> Unit
    }
}

@Composable
private fun UpdateAvailableDialog(release: UpdateRelease, manager: UpdateManager) {
    AlertDialog(
        onDismissRequest = { manager.onLater() },
        icon = { UpdateIcon() },
        title = { Text("Update available", textAlign = TextAlign.Center) },
        text = {
            Column {
                VersionRow(current = manager.currentVersionName, latest = release.versionName)
                release.releaseTitle?.takeIf { it.isNotBlank() }?.let { title ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                NotesBox(release.notes)
            }
        },
        dismissButton = {
            TextButton(onClick = { manager.onLater() }) { Text("Later") }
        },
        confirmButton = {
            Button(onClick = { manager.onUpdateNow() }) { Text("Update now") }
        },
    )
}

@Composable
private fun UpdateDownloadingDialog(state: UpdateUiState.Downloading, manager: UpdateManager) {
    AlertDialog(
        onDismissRequest = { manager.cancelDownload() },
        icon = { UpdateIcon() },
        title = { Text("Downloading update", textAlign = TextAlign.Center) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val fraction = if (state.totalBytes > 0) {
                    (state.bytesRead.toDouble() / state.totalBytes).coerceIn(0.0, 1.0)
                } else null
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.toFloat() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "${(fraction * 100).toInt()}% · ${manager.progressLabel(state.bytesRead, state.totalBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    // Server did not send a length: show indeterminate progress.
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        manager.progressLabel(state.bytesRead, state.totalBytes),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        dismissButton = {},
        confirmButton = {
            TextButton(onClick = { manager.cancelDownload() }) { Text("Cancel") }
        },
    )
}

@Composable
private fun UpdateReadyDialog(state: UpdateUiState.ReadyToInstall, manager: UpdateManager) {
    AlertDialog(
        onDismissRequest = { manager.onLater() },
        icon = { UpdateIcon() },
        title = { Text("Ready to install", textAlign = TextAlign.Center) },
        text = {
            Column {
                VersionRow(current = manager.currentVersionName, latest = state.release.versionName)
                Spacer(Modifier.height(12.dp))
                Text(
                    "The download is verified. Android will ask you to confirm " +
                        "the installation; READR keeps all your books, progress " +
                        "and settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { manager.onLater() }) { Text("Later") }
        },
        confirmButton = {
            Button(onClick = { manager.installUpdate() }) { Text("Install now") }
        },
    )
}

@Composable
private fun UpdateFailedDialog(state: UpdateUiState.Failed, manager: UpdateManager) {
    AlertDialog(
        onDismissRequest = { manager.onLater() },
        icon = { UpdateIcon() },
        title = { Text("Update not completed", textAlign = TextAlign.Center) },
        text = {
            Column {
                state.release?.let {
                    VersionRow(current = manager.currentVersionName, latest = it.versionName)
                    Spacer(Modifier.height(12.dp))
                }
                Text(
                    state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { manager.onLater() }) { Text("Later") }
        },
        confirmButton = {
            Button(onClick = { manager.onUpdateNow() }) { Text("Try again") }
        },
    )
}

/** Sage circle with the system-update glyph, used as the dialog icon. */
@Composable
private fun UpdateIcon() {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.size(44.dp),
    ) {
        Icon(
            Icons.Rounded.SystemUpdate,
            contentDescription = "Update",
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(10.dp),
        )
    }
}

/** "INSTALLED 1.2.0 → LATEST 1.3.0" pill row. */
@Composable
private fun VersionRow(current: String, latest: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        VersionPill(label = "INSTALLED", version = current, highlight = false, modifier = Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(16.dp),
        )
        VersionPill(label = "LATEST", version = latest, highlight = true, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun VersionPill(
    label: String,
    version: String,
    highlight: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (highlight) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        modifier = modifier,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                version.ifBlank { "unknown" },
                style = MaterialTheme.typography.titleMedium,
                color = if (highlight) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

/** Scrollable release-notes box on a soft cream surface. */
@Composable
private fun NotesBox(notes: String) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 190.dp)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(
                notes,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
