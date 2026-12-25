package com.readr.app.ui.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.readr.app.domain.model.ReadingMode

/**
 * The minimalist [ Vertical | Horizontal ] reading-mode selector in the top
 * chrome. Two compact chips inside one pill; the selected mode is filled.
 * The choice is persisted by the caller (DataStore) so every future document
 * opens in the same mode.
 */
@Composable
fun ReadingModeBar(
    mode: ReadingMode,
    onSelect: (ReadingMode) -> Unit,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(15.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.4f)),
        modifier = modifier,
    ) {
        Row(Modifier.padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
            ModeChip(
                mode = ReadingMode.VERTICAL,
                icon = Icons.Filled.MoreVert,
                selected = mode == ReadingMode.VERTICAL,
                onSelect = onSelect,
                tint = tint,
            )
            ModeChip(
                mode = ReadingMode.HORIZONTAL,
                icon = Icons.Filled.MoreHoriz,
                selected = mode == ReadingMode.HORIZONTAL,
                onSelect = onSelect,
                tint = tint,
            )
        }
    }
}

@Composable
private fun ModeChip(
    mode: ReadingMode,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onSelect: (ReadingMode) -> Unit,
    tint: Color,
) {
    val bg = if (selected) tint else Color.Transparent
    val fg = if (selected) Color(0xFF1C1A17) else tint.copy(alpha = 0.8f)
    Box(
        Modifier
            .padding(1.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable { onSelect(mode) }
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
            Text(
                mode.label,
                color = fg,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(start = 3.dp),
            )
        }
    }
}
