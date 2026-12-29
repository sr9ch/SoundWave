package dev.soundwave.app.ui.sheets

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.soundwave.app.BuildConfig
import dev.soundwave.app.R
import dev.soundwave.app.domain.StreamQuality
import dev.soundwave.app.ui.components.AccountAvatar
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.screens.chooseAudioOutput
import dev.soundwave.app.ui.state.AccentColor
import dev.soundwave.app.ui.state.ActiveModalSheet
import dev.soundwave.app.ui.state.AppLanguage
import dev.soundwave.app.ui.state.AppTheme
import dev.soundwave.app.ui.state.AppearanceSettings
import dev.soundwave.app.ui.state.PlayerSettings
import dev.soundwave.app.ui.state.SoundWaveUiState
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.AccentSoft
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.LocalSoundWaveColors
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

@Composable
internal fun SettingsScreen(
    state: SoundWaveUiState,
    padding: PaddingValues,
    onClose: () -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onEdit: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onSettingsChange: (PlayerSettings) -> Unit,
    onAppearanceChange: (AppearanceSettings) -> Unit,
    onAudioLab: () -> Unit,
    onExport: () -> Unit,
    onClearSearch: () -> Unit,
    onClearHistory: () -> Unit,
    onCheckUpdates: () -> Unit,
    includePreviews: Boolean = false,
    onTogglePreviews: (Boolean) -> Unit = {},
    onReset: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    val mainScroll = rememberScrollState()
    val current = page
    val settings = state.playerSettings
    val appearance = state.appearance
    val context = LocalContext.current
    val resources = LocalResources.current
    val signedIn = state.accountName != null
    // A cached account can be known even when /me is temporarily offline.
    val hasAccount = signedIn || state.accountId != null
    val back = { if (current == null) onClose() else page = null }
    BackHandler(enabled = !state.isNowPlayingOpen && state.activeSheet == ActiveModalSheet.NONE &&
        state.selectedArtist == null && state.selectedPlaylistId == null && state.profileEditor == null, onBack = back)

    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = back, modifier = Modifier.background(SurfaceElevated, CircleShape)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), tint = TextPrimary)
                }
                Text(
                    stringResource(current?.title ?: R.string.settings),
                    Modifier.weight(1f).padding(horizontal = 12.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = TextPrimary,
                )
                IconButton(onClick = { context.chooseAudioOutput(resources) }) {
                    Icon(Icons.Outlined.Cast, stringResource(R.string.audio_output), tint = TextSecondary)
                }
            }
            key(current) {
                val scroll = if (current == null) mainScroll else rememberScrollState()
                Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 18.dp, vertical = 10.dp)) {
                    when (current) {
                        null -> {
                            SettingsPage.entries.forEach { section ->
                                SettingsLink(stringResource(section.title)) { page = section }
                            }
                            if (hasAccount) SignOut(onLogout)
                        }
                        SettingsPage.ACCOUNT -> {
                            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                AccountAvatar(state.accountAvatarUrl, stringResource(R.string.profile_photo), 64.dp)
                                Column(Modifier.padding(start = 16.dp)) {
                                    Text(
                                        state.accountName ?: if (hasAccount) "SoundCloud" else stringResource(R.string.guest),
                                        style = MaterialTheme.typography.titleLarge, color = TextPrimary, fontWeight = FontWeight.Bold,
                                    )
                                    state.accountProfile?.takeIf { signedIn && it.id == state.accountId }
                                        ?.profileUrl?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let {
                                            Text(stringResource(R.string.profile_handle, it), color = TextSecondary)
                                        }
                                    Explanation(stringResource(when {
                                        signedIn -> R.string.signed_in
                                        hasAccount -> R.string.notice_profile_failed
                                        else -> R.string.not_signed_in
                                    }))
                                }
                            }
                            if (hasAccount) {
                                if (signedIn) SettingsLink(stringResource(R.string.edit_profile), onClick = onEdit)
                                SignOut(onLogout)
                            } else PrimaryButton(stringResource(R.string.sign_in_soundcloud), onLogin, Modifier.fillMaxWidth())
                        }
                        SettingsPage.APPEARANCE -> {
                            SectionTitle(stringResource(R.string.theme))
                            ChoiceRow(
                                options = listOf(
                                    AppTheme.BLACK to stringResource(R.string.theme_black),
                                    AppTheme.WHITE to stringResource(R.string.theme_white),
                                    AppTheme.SYSTEM to stringResource(R.string.theme_system),
                                ), selected = appearance.theme,
                            ) { onAppearanceChange(appearance.copy(theme = it)) }
                            AccentPicker(appearance, onAppearanceChange)
                        }
                        SettingsPage.LANGUAGE -> ChoiceRow(
                            options = listOf(AppLanguage.RUSSIAN to "Русский", AppLanguage.ENGLISH to "English"),
                            selected = appearance.language,
                        ) { onAppearanceChange(appearance.copy(language = it)) }
                        SettingsPage.PLAYBACK -> {
                            AutoplayToggle(state.autoplayRadio, onToggleAutoplay)
                            ToggleRow(
                                stringResource(R.string.timed_comments), settings.showTimedComments,
                                { onSettingsChange(settings.copy(showTimedComments = !settings.showTimedComments)) },
                                stringResource(R.string.timed_comments_hint),
                            )
                            SettingsLink(stringResource(R.string.audio_lab), onClick = onAudioLab)
                        }
                        SettingsPage.GESTURES -> {
                            ToggleRow(
                                stringResource(R.string.tap_artwork), settings.tapToPlayPause,
                                { onSettingsChange(settings.copy(tapToPlayPause = !settings.tapToPlayPause)) },
                                stringResource(R.string.tap_artwork_hint),
                            )
                            ToggleRow(
                                stringResource(R.string.swipe), settings.swipeToSkip,
                                { onSettingsChange(settings.copy(swipeToSkip = !settings.swipeToSkip)) },
                                stringResource(R.string.swipe_hint),
                            )
                        }
                        SettingsPage.QUALITY -> {
                            ChoiceRow(
                                listOf(StreamQuality.BEST to stringResource(R.string.best_available),
                                    StreamQuality.DATA_SAVER to stringResource(R.string.data_saver)), settings.quality,
                            ) { onSettingsChange(settings.copy(quality = it)) }
                            Explanation(stringResource(R.string.quality_hint))
                        }
                        SettingsPage.DOWNLOADS -> DownloadsSettings(state, onSettingsChange, onExport)
                        SettingsPage.PRIVACY -> PrivacySettings(state, onClearSearch, onClearHistory)
                        SettingsPage.NOTIFICATIONS -> NotificationSettings()
                        SettingsPage.UPDATES -> {
                            SectionTitle("SoundWave ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                            ToggleRow(
                                stringResource(R.string.preview_builds),
                                includePreviews,
                                { onTogglePreviews(!includePreviews) },
                                stringResource(R.string.preview_builds_hint),
                            )
                            SettingsLink(stringResource(R.string.check_github), onClick = onCheckUpdates)
                        }
                        SettingsPage.SUPPORT -> SupportSettings()
                        SettingsPage.LEGAL -> LegalSettings()
                        SettingsPage.TROUBLESHOOTING -> TroubleshootingSettings(onReset)
                    }
                }
            }
        }
    }
}

private enum class SettingsPage(@get:StringRes val title: Int) {
    ACCOUNT(R.string.account), APPEARANCE(R.string.appearance), LANGUAGE(R.string.language),
    PLAYBACK(R.string.playback), GESTURES(R.string.gestures), QUALITY(R.string.streaming_quality),
    DOWNLOADS(R.string.downloads), PRIVACY(R.string.privacy_social), NOTIFICATIONS(R.string.notifications),
    UPDATES(R.string.updates), SUPPORT(R.string.support), LEGAL(R.string.legal), TROUBLESHOOTING(R.string.troubleshooting),
}

@Composable
internal fun SettingsLink(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val tint = if (enabled) TextPrimary else TextSecondary
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 58.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp), color = tint, style = MaterialTheme.typography.titleMedium)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = tint, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun SignOut(onLogout: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Button(
        onClick = { confirm = true }, modifier = Modifier.padding(vertical = 18.dp).fillMaxWidth().heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated, contentColor = TextPrimary),
    ) { Text(stringResource(R.string.sign_out), fontWeight = FontWeight.Bold) }
    if (confirm) ConfirmAction(R.string.sign_out, R.string.logout_hint, { confirm = false }, onLogout)
}

@Composable
internal fun ConfirmAction(@StringRes action: Int, @StringRes explanation: Int, dismiss: () -> Unit, run: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        text = { Text(stringResource(explanation)) },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton(onClick = { dismiss(); run() }) { Text(stringResource(action)) } },
    )
}

@Composable
internal fun Explanation(text: String) {
    Text(text, Modifier.padding(vertical = 8.dp), color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun SectionTitle(title: String) {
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
