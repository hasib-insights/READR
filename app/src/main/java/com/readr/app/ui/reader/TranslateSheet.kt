package com.readr.app.ui.reader

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.readr.app.data.prefs.PreferencesRepository
import com.readr.app.util.Translate
import kotlinx.coroutines.launch

private val SageBorder = Color(0xFF5B7B58)

/**
 * The translate sheet: pick source and target languages, then open the
 * official Google Translate web app with the selected text prefilled.
 *
 * READR holds no API keys, adds no INTERNET permission and never sends
 * anything on its own — the user's browser does, with exactly the text they
 * selected and nothing else.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TranslateSheet(
    text: String,
    prefsRepo: PreferencesRepository,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val savedSource by prefsRepo.translateSource
        .collectAsStateWithLifecycle(initialValue = Translate.AUTO)
    val savedTarget by prefsRepo.translateTarget
        .collectAsStateWithLifecycle(initialValue = "en")

    var source by remember(savedSource) { mutableStateOf(savedSource) }
    var target by remember(savedTarget) { mutableStateOf(savedTarget) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
        ) {
            Text("Translate", style = MaterialTheme.typography.titleMedium)

            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant,
                        RoundedCornerShape(10.dp),
                    )
                    .padding(12.dp),
            )

            LanguageRow(
                label = "From",
                selected = source,
                includeAuto = true,
                onSelect = { source = it },
            )
            LanguageRow(
                label = "To",
                selected = target,
                includeAuto = false,
                onSelect = { target = it },
            )

            Button(
                onClick = {
                    val url = Translate.buildUrl(text, source, target)
                    val opened = runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.isSuccess
                    if (!opened) {
                        Toast.makeText(context, "No browser available", Toast.LENGTH_SHORT).show()
                    } else {
                        scope.launch {
                            prefsRepo.setTranslateSource(source)
                            prefsRepo.setTranslateTarget(target)
                        }
                    }
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
            ) {
                Text("Open in Google Translate")
            }

            Text(
                "Only the text you selected is sent to Google Translate, through your " +
                    "browser. READR itself stays offline — it has no internet permission.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageRow(
    label: String,
    selected: String,
    includeAuto: Boolean,
    onSelect: (String) -> Unit,
) {
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 16.dp, bottom = 6.dp),
    )
    FlowRow {
        if (includeAuto) {
            LanguageChip(
                selected = selected == Translate.AUTO,
                label = "Detect language",
                onClick = { onSelect(Translate.AUTO) },
            )
        }
        for (language in Translate.LANGUAGES) {
            LanguageChip(
                selected = selected == language.code,
                label = language.label,
                onClick = { onSelect(language.code) },
            )
        }
    }
}

@Composable
private fun LanguageChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        modifier = Modifier
            .padding(end = 8.dp, bottom = 8.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                RoundedCornerShape(14.dp),
            )
            .border(
                1.dp,
                if (selected) SageBorder else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    )
}
