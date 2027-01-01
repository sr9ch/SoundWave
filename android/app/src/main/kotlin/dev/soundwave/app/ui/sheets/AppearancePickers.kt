package dev.soundwave.app.ui.sheets

import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import dev.soundwave.app.R
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AccentGroup
import dev.soundwave.app.ui.state.AppIcon
import dev.soundwave.app.ui.state.AppTheme
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentSoft
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.LocalSoundWaveColors
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.ui.theme.contrastingInk
import dev.soundwave.app.ui.theme.palette

@Composable
internal fun ThemePicker(appearance: AppearanceSettings, onChange: (AppearanceSettings) -> Unit) {
    SectionTitle(stringResource(R.string.theme_collection))
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppTheme.collection.chunked(2).forEach { themes ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                themes.forEach { theme ->
                    val palette = theme.palette(systemDark = false)
                    val checked = theme == appearance.theme
                    val shape = RoundedCornerShape(16.dp)
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(shape).background(palette.bgCanvas)
                            .border(if (checked) 2.dp else 1.dp, if (checked) Accent else BorderSubtle, shape)
                            .selectable(checked, role = Role.RadioButton) { onChange(appearance.selectTheme(theme)) }
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().background(palette.surfaceBase, RoundedCornerShape(10.dp)).padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Spacer(Modifier.fillMaxWidth(.85f).height(5.dp).background(palette.textPrimary, CircleShape))
                                Spacer(Modifier.fillMaxWidth(.58f).height(4.dp).background(palette.textMuted, CircleShape))
                            }
                            Box(Modifier.size(22.dp).background(palette.defaultAccent, CircleShape), Alignment.Center) {
                                if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), palette.defaultAccent.contrastingInk())
                            }
                        }
                        Text(stringResource(theme.label), style = MaterialTheme.typography.labelLarge, color = palette.textPrimary)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AccentPicker(appearance: AppearanceSettings, onChange: (AppearanceSettings) -> Unit) {
    val colors = LocalSoundWaveColors.current
    val selected = appearance.accent
    var editing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        SectionTitle(stringResource(R.string.accent_color))
        val caption = when {
            selected == AccentColor.CUSTOM -> "#${appearance.customAccentRgb.hexRgb()}"
            selected.group != null -> stringResource(selected.label)
            else -> null
        }
        if (caption != null) Text(caption, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in listOf(AccentColor.THEME, AccentColor.SYSTEM, AccentColor.CUSTOM)) {
                val checked = selected == choice
                val shape = RoundedCornerShape(12.dp)
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape)
                        .background(if (checked) AccentSoft else SurfaceElevated)
                        .border(1.dp, if (checked) Accent else BorderSubtle, shape)
                        .selectable(checked, role = Role.RadioButton) {
                            if (choice == AccentColor.CUSTOM) editing = true
                            else onChange(appearance.copy(accent = choice))
                        }.padding(horizontal = 4.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val swatch = colors.swatch(choice)
                    Box(Modifier.size(22.dp).background(swatch, CircleShape), contentAlignment = Alignment.Center) {
                        if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = swatch.contrastingInk())
                        else if (choice == AccentColor.CUSTOM) Icon(Icons.Rounded.Edit, null, Modifier.size(14.dp), tint = swatch.contrastingInk())
                    }
                    Text(stringResource(choice.label), style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary, textAlign = TextAlign.Center)
                }
            }
        }
        AccentGroup.entries.forEach { group ->
            Text(stringResource(group.label), Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.labelLarge, color = TextSecondary)
            Row(Modifier.fillMaxWidth()) {
                AccentColor.presets.filter { it.group == group }.forEach { choice ->
                    val checked = choice == selected
                    val label = stringResource(choice.label)
                    Box(
                        Modifier.weight(1f).height(48.dp).clip(CircleShape)
                            .selectable(checked, role = Role.RadioButton) { onChange(appearance.copy(accent = choice)) }
                            .semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (checked) Box(Modifier.size(42.dp).border(2.dp, Accent, CircleShape))
                        Box(Modifier.size(32.dp).background(colors.swatch(choice), CircleShape), contentAlignment = Alignment.Center) {
                            if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }
            }
        }
    }
    if (editing) {
        CustomAccentDialog(
            initialRgb = appearance.customAccentRgb,
            onDismiss = { editing = false },
            onSave = { rgb ->
                onChange(appearance.copy(accent = AccentColor.CUSTOM, customAccentRgb = rgb))
                editing = false
            },
        )
    }
}

@Composable
internal fun AppIconPicker(appearance: AppearanceSettings, onChange: (AppearanceSettings) -> Unit) {
    SectionTitle(stringResource(R.string.app_icon))
    ToggleRow(stringResource(R.string.icon_match_theme), appearance.matchIconToTheme, {
        onChange(appearance.copy(matchIconToTheme = !appearance.matchIconToTheme))
    })
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AppIcon.entries.chunked(4).forEach { icons ->
            Row(Modifier.fillMaxWidth()) {
                icons.forEach { icon ->
                    val selected = appearance.effectiveIcon == icon
                    val label = stringResource(R.string.icon_name, stringResource(icon.label))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        val shape = RoundedCornerShape(30)
                        val border = if (selected) Modifier.border(2.dp, Accent, shape) else Modifier
                        IconPreview(icon, Modifier.size(68.dp).clip(shape).then(border)
                            .selectable(selected, role = Role.RadioButton) {
                                onChange(appearance.copy(appIcon = icon, matchIconToTheme = false))
                            }.semantics { contentDescription = label }.padding(5.dp))
                    }
                }
            }
        }
    }
    Text(stringResource(R.string.icon_name, stringResource(appearance.effectiveIcon.label)),
        Modifier.fillMaxWidth().padding(top = 10.dp), textAlign = TextAlign.Center,
        style = MaterialTheme.typography.labelLarge, color = TextPrimary)
    Explanation(stringResource(R.string.icon_delay_hint))
}

@Composable
private fun IconPreview(icon: AppIcon, modifier: Modifier) {
    // Draw the launcher's actual layers, replacing only the device-specific mask.
    val resources = LocalResources.current
    val drawable = remember(resources, icon) { ResourcesCompat.getDrawable(resources, icon.drawable, null) } ?: return
    val shape = RoundedCornerShape(28)
    Canvas(modifier.clip(shape).border(1.dp, BorderSubtle, shape)) {
        val side = size.minDimension.toInt()
        drawIntoCanvas { canvas ->
            if (drawable !is AdaptiveIconDrawable) {
                drawable.setBounds(0, 0, side, side)
                drawable.draw(canvas.nativeCanvas)
                return@drawIntoCanvas
            }
            val inset = (side * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
            drawable.background.setBounds(0, 0, side, side)
            drawable.background.draw(canvas.nativeCanvas)
            drawable.foreground.setBounds(-inset, -inset, side + inset, side + inset)
            drawable.foreground.draw(canvas.nativeCanvas)
        }
    }
}
