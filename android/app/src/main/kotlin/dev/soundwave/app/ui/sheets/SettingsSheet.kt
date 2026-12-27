package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.AppLanguage
import dev.soundwave.app.ui.state.AppTheme
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.PlayerSettings
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentSoft
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.LocalSoundWaveColors
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

@Composable
internal fun SettingsSheet(
    settings: PlayerSettings,
    appearance: AppearanceSettings,
    autoplayRadio: Boolean,
    onToggleAutoplay: () -> Unit,
    onSettingsChange: (PlayerSettings) -> Unit,
    onAppearanceChange: (AppearanceSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSheet(stringResource(R.string.settings), onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SectionTitle(stringResource(R.string.appearance))
            ChoiceRow(
                options = listOf(
                    AppTheme.BLACK to stringResource(R.string.theme_black),
                    AppTheme.WHITE to stringResource(R.string.theme_white),
                    AppTheme.SYSTEM to stringResource(R.string.theme_system),
                ),
                selected = appearance.theme,
            ) { onAppearanceChange(appearance.copy(theme = it)) }
            AccentPicker(appearance, onAppearanceChange)

            HorizontalDivider(color = BorderSubtle)
            SectionTitle(stringResource(R.string.language))
            ChoiceRow(
                options = listOf(AppLanguage.RUSSIAN to "Русский", AppLanguage.ENGLISH to "English"),
                selected = appearance.language,
            ) { onAppearanceChange(appearance.copy(language = it)) }

            HorizontalDivider(Modifier.padding(top = 16.dp), color = BorderSubtle)
            SectionTitle(stringResource(R.string.playback))
            AutoplayToggle(autoplayRadio, onToggleAutoplay)
            ToggleRow(
                title = stringResource(R.string.timed_comments),
                subtitle = stringResource(R.string.timed_comments_hint),
                checked = settings.showTimedComments,
                onToggle = { onSettingsChange(settings.copy(showTimedComments = !settings.showTimedComments)) },
            )

            HorizontalDivider(color = BorderSubtle)
            SectionTitle(stringResource(R.string.gestures))
            ToggleRow(
                title = stringResource(R.string.tap_artwork),
                subtitle = stringResource(R.string.tap_artwork_hint),
                checked = settings.tapToPlayPause,
                onToggle = { onSettingsChange(settings.copy(tapToPlayPause = !settings.tapToPlayPause)) },
            )
            ToggleRow(
                title = stringResource(R.string.swipe),
                subtitle = stringResource(R.string.swipe_hint),
                checked = settings.swipeToSkip,
                onToggle = { onSettingsChange(settings.copy(swipeToSkip = !settings.swipeToSkip)) },
            )
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        title, Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = TextPrimary,
    )
}

@Composable
private fun <T> ChoiceRow(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectableGroup().background(SurfaceElevated, RoundedCornerShape(14.dp)).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (value, label) ->
            val checked = value == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (checked) TextPrimary else SurfaceElevated)
                    .selectable(checked, role = Role.RadioButton) { onSelect(value) }
                    .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (checked) BgCanvas else TextSecondary,
                    style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun AccentPicker(appearance: AppearanceSettings, onChange: (AppearanceSettings) -> Unit) {
    val colors = LocalSoundWaveColors.current
    val selected = appearance.accent
    var editing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.accent_color), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        val name = when (selected) {
            AccentColor.CUSTOM -> "#${appearance.customAccentRgb.hexRgb()}"
            AccentColor.SYSTEM -> "Android"
            else -> stringResource(selected.label)
        }
        Text(name, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
    }
    Column(Modifier.fillMaxWidth().selectableGroup().padding(top = 8.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AccentColor.presets.forEach { choice ->
                val checked = choice == selected
                val label = stringResource(choice.label)
                Box(
                    Modifier.size(48.dp).clip(CircleShape)
                        .selectable(checked, role = Role.RadioButton) { onChange(appearance.copy(accent = choice)) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    if (checked) Box(Modifier.size(42.dp).border(2.dp, Accent, CircleShape))
                    Box(Modifier.size(32.dp).background(colors.swatch(choice), CircleShape), contentAlignment = Alignment.Center) {
                        if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = BgCanvas)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (choice in listOf(AccentColor.SYSTEM, AccentColor.CUSTOM)) {
                val checked = selected == choice
                val shape = RoundedCornerShape(12.dp)
                Row(
                    Modifier.weight(1f).clip(shape)
                        .background(if (checked) AccentSoft else SurfaceElevated)
                        .border(1.dp, if (checked) Accent else BorderSubtle, shape)
                        .selectable(checked, role = Role.RadioButton) {
                            if (choice == AccentColor.CUSTOM) editing = true
                            else onChange(appearance.copy(accent = choice))
                        }
                        .heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(24.dp).background(colors.swatch(choice), CircleShape), contentAlignment = Alignment.Center) {
                        if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = BgCanvas)
                        else if (choice == AccentColor.CUSTOM) Icon(Icons.Rounded.Edit, null, Modifier.size(14.dp), tint = BgCanvas)
                    }
                    Text(stringResource(choice.label), style = MaterialTheme.typography.labelLarge, color = TextPrimary)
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

private val AccentColor.label: Int get() = when (this) {
    AccentColor.ORANGE -> R.string.orange
    AccentColor.BLUE -> R.string.blue
    AccentColor.SAGE -> R.string.sage
    AccentColor.LAVENDER -> R.string.lavender
    AccentColor.ROSE -> R.string.rose
    AccentColor.SYSTEM -> R.string.accent_system
    AccentColor.CUSTOM -> R.string.accent_custom
}
