package dev.soundwave.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.R
import dev.soundwave.app.domain.AppTab
import dev.soundwave.app.ui.theme.*

@Composable
internal fun SoundWaveNavigation(
    current: AppTab,
    onSelect: (AppTab) -> Unit,
    onCreate: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(BgCanvas).navigationBarsPadding().selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppTab.entries.forEach { tab ->
            if (tab == AppTab.SEARCH) {
                Box(Modifier.width(60.dp), contentAlignment = Alignment.Center) {
                    CreateAction(onCreate)
                }
            }
            val selected = current == tab
            val color = if (selected) TextPrimary else TextMuted
            Column(
                modifier = Modifier.weight(1f)
                    .selectable(selected, role = Role.Tab) { onSelect(tab) }
                    .heightIn(min = 56.dp).padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (tab == AppTab.FEED || tab == AppTab.LIBRARY) {
                    Spacer(
                        Modifier.size(24.dp).drawBehind {
                            val style = if (selected) Fill else Stroke(1.45.dp.toPx())
                            if (tab == AppTab.FEED) {
                                drawRect(color, Offset(4.dp.toPx(), 9.dp.toPx()), Size(16.dp.toPx(), 11.dp.toPx()), style = style)
                                for (i in 0..1) {
                                    val y = (6 - i * 3).dp.toPx()
                                    val x = (5 + i * 2).dp.toPx()
                                    drawLine(color, Offset(x, y), Offset(size.width - x, y), 1.5.dp.toPx())
                                }
                            } else {
                                for (i in 0..1) {
                                    drawRect(color, Offset((3 + i * 6).dp.toPx(), 4.dp.toPx()), Size(3.dp.toPx(), 16.dp.toPx()), style = style)
                                }
                                val w = 3.dp.toPx()
                                val h = 16.dp.toPx()
                                val x = 14.5.dp.toPx()
                                val y = 4.5.dp.toPx()
                                val path = androidx.compose.ui.graphics.Path().apply {
                                    moveTo(x, y)
                                    lineTo(x + w, y - 0.8.dp.toPx())
                                    lineTo(x + w * 2.4f, y + h - 0.8.dp.toPx())
                                    lineTo(x + w * 1.4f, y + h)
                                    close()
                                }
                                drawPath(path, color, style = style)
                            }
                        },
                    )
                } else {
                    Icon(tabIcon(tab, selected), null, Modifier.size(25.dp), tint = color)
                }
                Text(
                    stringResource(tab.labelRes), color = color, fontSize = 10.5.sp, lineHeight = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
internal fun CreateAction(onClick: () -> Unit) {
    IconButton(onClick, modifier = Modifier.size(52.dp)) {
        Box(
            Modifier.size(46.dp, 32.dp).border(1.dp, BorderSubtle, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.Add, stringResource(R.string.create_playlist), tint = TextSecondary)
        }
    }
}
