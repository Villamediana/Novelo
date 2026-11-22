package com.villamediana.novelo.ui.entry

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.villamediana.novelo.R
import com.villamediana.novelo.data.Kind
import com.villamediana.novelo.settings.t
import com.villamediana.novelo.ui.components.NoveloIcons
import com.villamediana.novelo.ui.sheets.NoveloSheet
import com.villamediana.novelo.ui.theme.NoveloColors

/**
 * "Mudar o tipo" (1.82): the model put it in the wrong place, she says where it goes — a task, a note, the
 * diary, a medicine. [onPick] gets "task", "note", "diary" or "med" (see Mind.reclassify); where it is now
 * says "agora" and can't be picked.
 */
@Composable
internal fun RedoSheet(current: Kind, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    NoveloSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Text(t(R.string.redo_title), style = MaterialTheme.typography.headlineSmall, color = NoveloColors.Text)
            Text(t(R.string.redo_line), style = MaterialTheme.typography.bodyMedium, color = NoveloColors.TextMuted, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            listOf(
                Triple("task", R.string.kind_task, NoveloIcons.Steps),
                Triple("note", R.string.kind_note, NoveloIcons.Pencil),
                Triple("diary", R.string.kind_diary, NoveloIcons.Calendar),
                Triple("med", R.string.med_kind, NoveloIcons.Pill),
            ).forEach { (key, name, icon) ->
                val now = key == current.key
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = !now) { onPick(key) }
                        .padding(horizontal = 6.dp)
                        .testTag("redo-$key"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, null, tint = if (now) NoveloColors.TextFaint else NoveloColors.Accent, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(14.dp))
                    Text(t(name), style = MaterialTheme.typography.titleMedium, color = if (now) NoveloColors.TextFaint else NoveloColors.Text, modifier = Modifier.weight(1f))
                    if (now) Text(t(R.string.redo_now), style = MaterialTheme.typography.labelMedium, color = NoveloColors.TextFaint)
                }
            }
        }
    }
}
