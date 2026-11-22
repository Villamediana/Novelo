package com.villamediana.novelo.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.villamediana.novelo.R
import com.villamediana.novelo.data.Entry
import com.villamediana.novelo.mind.Tip
import com.villamediana.novelo.settings.t
import com.villamediana.novelo.ui.components.CheckCircle
import com.villamediana.novelo.ui.components.GroupGap
import com.villamediana.novelo.ui.components.NoveloIcons
import com.villamediana.novelo.ui.components.SectionLabel
import com.villamediana.novelo.ui.components.StitchColor
import com.villamediana.novelo.ui.components.stitched
import com.villamediana.novelo.ui.components.groupShape
import com.villamediana.novelo.ui.home.QuietIcon
import com.villamediana.novelo.ui.theme.NoveloColors

/**
 * Hoje › "Vale adiantar" (1.82): what the model saw worth doing soon, quiet, above the day — each one a line to
 * tick (the step or the task itself), a touch on the words opens the task, an × hides it; "Ocultar por hoje"
 * hides them all until tomorrow.
 */
@Composable
internal fun AdviceBlock(
    tips: List<Pair<Tip, Entry>>,
    onTick: (Tip, Entry) -> Unit,
    onOpen: (Long) -> Unit,
    onHide: (Tip) -> Unit,
    onHideAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().testTag("advice")) {
        Row(verticalAlignment = Alignment.Bottom) {
            SectionLabel(t(R.string.advice_title), Modifier.weight(1f))
            Text(
                t(R.string.advice_hide_all),
                style = MaterialTheme.typography.labelMedium,
                color = NoveloColors.TextFaint,
                modifier = Modifier.padding(bottom = 4.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onHideAll).padding(horizontal = 8.dp, vertical = 6.dp).testTag("advice-hide-all"),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(GroupGap)) {
            tips.forEachIndexed { i, (tip, e) ->
                val shape = groupShape(i, tips.size, outer = 22.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(NoveloColors.Surface)
                        .stitched(shape, StitchColor)
                        .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                        .testTag("advice-$i"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CheckCircle(false, NoveloColors.Accent, { onTick(tip, e) }, size = 20.dp)
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onOpen(e.id) }.padding(vertical = 6.dp)) {
                        Text(tip.step ?: e.title, style = MaterialTheme.typography.titleMedium, color = NoveloColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        // A step says whose it is; then why now.
                        Text(
                            if (tip.step != null) e.title + " · " + tip.why else tip.why,
                            style = MaterialTheme.typography.bodySmall,
                            color = NoveloColors.TextMuted,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    QuietIcon(NoveloIcons.Close, t(R.string.advice_hide), { onHide(tip) }, alpha = 0.35f, size = 40.dp)
                }
            }
        }
    }
}
