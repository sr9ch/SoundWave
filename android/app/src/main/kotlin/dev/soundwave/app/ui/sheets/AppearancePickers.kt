package dev.soundwave.app.ui.sheets

import android.graphics.drawable.AdaptiveIconDrawable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import dev.soundwave.app.R
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AccentGroup
import dev.soundwave.app.ui.state.AppIcon
import dev.soundwave.app.ui.state.AppThemeFamily
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.ThemeMode
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentSoft
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.LocalSoundWaveColors
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import dev.soundwave.app.ui.theme.ThemePalette
import dev.soundwave.app.ui.theme.contrastingInk
import dev.soundwave.app.ui.theme.palette

@Composable
internal fun AppearanceSections(
    appearance: AppearanceSettings,
    pendingIconRestart: Boolean = false,
    onChange: (AppearanceSettings) -> Unit,
    onRestartForIcon: () -> Unit = {},
) {
    val systemDark = isSystemInDarkTheme()
    Column(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        AppearancePreviewCard(appearance, systemDark)
        ThemeSectionCard(appearance, systemDark, onChange)
        AccentSectionCard(appearance, onChange)
        AppIconSectionCard(appearance, systemDark, pendingIconRestart, onChange, onRestartForIcon)
        OutlinedButton(
            onClick = {
                onChange(AppearanceSettings(language = appearance.language))
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 2.dp, bottom = 10.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
            border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle),
        ) {
            Text(stringResource(R.string.reset_appearance), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    summary: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SurfaceBase)
            .border(1.dp, BorderSubtle, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (summary != null) {
                Text(
                    summary,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        content()
    }
}

@Composable
private fun AppearancePreviewCard(appearance: AppearanceSettings, systemDark: Boolean) {
    val activeDark = appearance.isDark(systemDark)
    val activePaletteLabel = stringResource(appearance.themeFamily.variantLabel(activeDark))
    val modeLabel = stringResource(if (activeDark) R.string.mode_dark else R.string.mode_light)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(BgCanvas)
            .border(1.dp, BorderSubtle, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.appearance_preview),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = TextMuted,
            )
            Text(
                "$modeLabel · $activePaletteLabel",
                style = MaterialTheme.typography.labelMedium,
                color = Accent,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(SurfaceBase)
                .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(AccentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.GraphicEq, null, Modifier.size(22.dp), tint = Accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "SoundWave Preview",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Spacer(Modifier.weight(0.55f).height(4.dp).background(Accent, CircleShape))
                    Spacer(Modifier.weight(0.45f).height(4.dp).background(SurfaceElevated, CircleShape))
                }
            }
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(Accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

@Composable
private fun ThemeSectionCard(
    appearance: AppearanceSettings,
    systemDark: Boolean,
    onChange: (AppearanceSettings) -> Unit,
) {
    SettingsSectionCard(
        title = stringResource(R.string.theme),
        summary = stringResource(appearance.themeMode.label),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectableGroup()
                .background(SurfaceElevated, RoundedCornerShape(14.dp))
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemeMode.entries.forEach { mode ->
                val checked = mode == appearance.themeMode
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (checked) TextPrimary else SurfaceElevated)
                        .selectable(checked, role = Role.RadioButton) { onChange(appearance.selectMode(mode)) }
                        .heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(mode.label),
                        color = if (checked) BgCanvas else TextSecondary,
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }

        val activeDark = appearance.isDark(systemDark)
        val splitPreview = appearance.themeMode == ThemeMode.SYSTEM
        UniversalThemeGrid(
            selected = appearance.themeFamily,
            activeDark = activeDark,
            splitPreview = splitPreview,
            onSelect = { onChange(appearance.selectTheme(it)) },
        )
    }
}

@Composable
private fun UniversalThemeGrid(
    selected: AppThemeFamily,
    activeDark: Boolean,
    splitPreview: Boolean,
    onSelect: (AppThemeFamily) -> Unit,
) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppThemeFamily.entries.chunked(2).forEach { row ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { family ->
                    val palette = family.palette(activeDark)
                    val checked = family == selected
                    val shape = RoundedCornerShape(16.dp)
                    val labelRes = if (splitPreview) family.familyLabel else family.variantLabel(activeDark)
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(shape).background(palette.bgCanvas)
                            .border(if (checked) 2.dp else 1.dp, if (checked) Accent else palette.borderSubtle, shape)
                            .selectable(checked, role = Role.RadioButton) { onSelect(family) }
                            .padding(11.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (splitPreview) {
                            SplitPalettePreview(family.palette(dark = true), family.palette(dark = false), checked)
                        } else {
                            SinglePalettePreview(palette, checked)
                        }
                        Text(
                            stringResource(labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SinglePalettePreview(palette: ThemePalette, checked: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(palette.surfaceBase, RoundedCornerShape(10.dp)).padding(9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Spacer(Modifier.fillMaxWidth(.85f).height(5.dp).background(palette.textPrimary, CircleShape))
            Spacer(Modifier.fillMaxWidth(.55f).height(4.dp).background(palette.textMuted, CircleShape))
        }
        Box(Modifier.size(20.dp).background(palette.defaultAccent, CircleShape), Alignment.Center) {
            if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), palette.defaultAccent.contrastingInk())
        }
    }
}

@Composable
private fun SplitPalettePreview(darkPalette: ThemePalette, lightPalette: ThemePalette, checked: Boolean) {
    Row(
        Modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(10.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.weight(1f).fillMaxHeight().background(darkPalette.surfaceBase).padding(horizontal = 7.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Spacer(Modifier.size(10.dp).background(darkPalette.defaultAccent, CircleShape))
        }
        Box(
            Modifier.weight(1f).fillMaxHeight().background(lightPalette.surfaceBase).padding(horizontal = 7.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(Modifier.size(18.dp).background(lightPalette.defaultAccent, CircleShape), Alignment.Center) {
                if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(12.dp), lightPalette.defaultAccent.contrastingInk())
            }
        }
    }
}

@Composable
private fun AccentSectionCard(appearance: AppearanceSettings, onChange: (AppearanceSettings) -> Unit) {
    val colors = LocalSoundWaveColors.current
    val selected = appearance.accent
    var editing by rememberSaveable { mutableStateOf(false) }
    val caption = when (selected) {
        AccentColor.CUSTOM -> "#${appearance.customAccentRgb.hexRgb()}"
        else -> stringResource(selected.label)
    }
    SettingsSectionCard(
        title = stringResource(R.string.accent_color),
        summary = caption,
    ) {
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
                        Text(
                            stringResource(choice.label),
                            style = MaterialTheme.typography.labelMedium,
                            color = TextPrimary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            AccentGroup.entries.forEach { group ->
                Text(
                    stringResource(group.label),
                    Modifier.padding(top = 12.dp, bottom = 2.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                )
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
private fun AppIconSectionCard(
    appearance: AppearanceSettings,
    systemDark: Boolean,
    pendingIconRestart: Boolean,
    onChange: (AppearanceSettings) -> Unit,
    onRestartForIcon: () -> Unit,
) {
    val activeIcon = appearance.activeIcon(systemDark)
    SettingsSectionCard(
        title = stringResource(R.string.app_icon),
        summary = stringResource(activeIcon.label),
    ) {
        ToggleRow(stringResource(R.string.icon_match_theme), appearance.matchIconToTheme, {
            onChange(appearance.copy(matchIconToTheme = !appearance.matchIconToTheme))
        })
        if (pendingIconRestart) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(AccentSoft)
                    .border(1.dp, Accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.RestartAlt, null, Modifier.size(20.dp), tint = Accent)
                Text(
                    stringResource(R.string.icon_restart_required),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = TextPrimary,
                )
                TextButton(onClick = onRestartForIcon) {
                    Text(
                        stringResource(R.string.restart_app),
                        style = MaterialTheme.typography.labelLarge,
                        color = Accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIcon.entries.chunked(4).forEach { icons ->
                Row(Modifier.fillMaxWidth()) {
                    icons.forEach { icon ->
                        val selected = activeIcon == icon
                        val label = stringResource(R.string.icon_name, stringResource(icon.label))
                        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                            val shape = RoundedCornerShape(30)
                            val border = if (selected) Modifier.border(2.dp, Accent, shape) else Modifier
                            IconPreview(
                                icon,
                                Modifier.size(64.dp).clip(shape).then(border)
                                    .selectable(selected, role = Role.RadioButton) {
                                        onChange(appearance.copy(appIcon = icon, matchIconToTheme = false))
                                    }.semantics { contentDescription = label }.padding(5.dp),
                            )
                        }
                    }
                    repeat(4 - icons.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        Explanation(stringResource(R.string.icon_delay_hint))
    }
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
