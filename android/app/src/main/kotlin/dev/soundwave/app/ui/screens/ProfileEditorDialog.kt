package dev.soundwave.app.ui.screens

import android.content.ContentResolver
import android.content.Context
import android.media.ThumbnailUtils
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import dev.soundwave.app.R
import dev.soundwave.app.domain.ProfileChange
import dev.soundwave.app.ui.components.AccountAvatar
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.state.ProfileEditorState
import dev.soundwave.app.ui.theme.*
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ProfileEditorDialog(
    editor: ProfileEditorState,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (ProfileChange) -> Unit,
    bannerUrl: String? = null,
) {
    // Private fields, photo bytes and picker URIs must not enter saved instance state.
    val profile = editor.profile
    var draft by remember(profile?.artist?.id) { mutableStateOf(profile?.fields) }
    val fields = draft
    var confirmName by remember { mutableStateOf(false) }
    var editingBio by remember { mutableStateOf(false) }
    val enabled = !editor.saving
    // Keep hidden first/last names exactly as read. ProfileApi only sends the changed keys.
    val clean = fields?.let { profile?.fields?.applyEdits(it) }
    ProfilePage(R.string.edit_profile, onDismiss, Modifier.testTag("profile_editor"), enabled, action = {
        val canSave = enabled && profile != null && fields?.valid == true && clean != profile.fields
        ProfileSave(if (enabled) R.string.save else R.string.saving, canSave) {
            if (profile != null && clean != null) {
                if (profile.artist.isVerified && clean.username != profile.fields.username) confirmName = true
                else onSave(ProfileChange.Metadata(clean))
            }
        }
    }) {
        if (editor.saving || (profile == null && editor.error == null)) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Accent)
        }
        editor.error?.let {
            Text(stringResource(it), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = StatusError)
            if (profile == null) Box(Modifier.padding(16.dp)) { PrimaryButton(stringResource(R.string.retry), onRetry) }
        }
        if (profile != null && fields != null) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                ProfilePhotos(profile.artist.bannerUrl ?: bannerUrl, profile.artist.avatarUrl, enabled, onSave)
                Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
                    ProfileInput(R.string.display_name, fields.username, enabled, 50, required = true) {
                        draft = fields.copy(username = it)
                    }
                    ProfileInput(R.string.city, fields.city, enabled, 35) { draft = fields.copy(city = it) }
                    ProfileCountryField(fields.countryCode, enabled) { draft = fields.copy(countryCode = it) }
                    ProfileLink(R.string.bio, Modifier.testTag("profile_bio"), enabled, { editingBio = true }) {
                        Text(fields.description.ifBlank { stringResource(R.string.bio) }, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
                    }
                }
            }
        }
        if (editingBio && fields != null) {
            var bio by remember { mutableStateOf(fields.description) }
            ProfilePage(R.string.bio, { editingBio = false }, action = {
                ProfileSave(R.string.done, true) {
                    draft = fields.copy(description = bio)
                    editingBio = false
                }
            }) {
                TextField(value = bio, onValueChange = { bio = it }, modifier = Modifier.fillMaxSize().testTag("bio_input"),
                    placeholder = { Text(stringResource(R.string.bio)) }, colors = TextFieldDefaults.colors(
                        focusedContainerColor = SurfaceBase, unfocusedContainerColor = SurfaceBase,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = TextPrimary, unfocusedTextColor = TextPrimary, cursorColor = Accent,
                    ))
            }
        }
        if (confirmName && clean != null) {
            AlertDialog(onDismissRequest = { confirmName = false }, text = { Text(stringResource(R.string.verified_name_warning)) },
                confirmButton = { TextButton(onClick = { confirmName = false; onSave(ProfileChange.Metadata(clean)) }) {
                    Text(stringResource(R.string.save))
                } }, dismissButton = { TextButton(onClick = { confirmName = false }) { Text(stringResource(R.string.cancel)) } })
        }
    }
}

/** A full-window page above both entry points (profile and settings), including the mini player. */
@Composable
internal fun ProfilePage(
    title: Int, onBack: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    action: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
        dismissOnBackPress = enabled, dismissOnClickOutside = false,
    )) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        val dark = LocalSoundWaveColors.current.dark
        SideEffect {
            if (window != null) WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        Surface(modifier.fillMaxSize(), color = SurfaceBase, contentColor = TextPrimary) {
            Box(Modifier.safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 10.dp, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack, enabled = enabled, modifier = Modifier.testTag(if (title == R.string.edit_profile) "editor_back" else "profile_page_back")) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back),
                                Modifier.size(34.dp).background(SurfaceHigh, CircleShape).padding(5.dp), tint = TextPrimary)
                        }
                        Text(stringResource(title), Modifier.weight(1f).padding(horizontal = 12.dp).semantics { heading() },
                            style = MaterialTheme.typography.headlineMedium, fontSize = 20.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, color = TextPrimary)
                        action()
                    }
                    content()
                }
            }
        }
    }
}

@Composable
private fun ProfileSave(label: Int, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = TextPrimary, contentColor = BgCanvas,
            disabledContainerColor = TextPrimary.copy(alpha = 0.6f), disabledContentColor = BgCanvas)) {
        Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun ProfileInput(
    label: Int, value: String, enabled: Boolean, limit: Int, required: Boolean = false, onChange: (String) -> Unit,
) {
    val title = stringResource(label)
    val invalid = (required && value.isBlank()) || value.length > limit
    val tone = if (invalid) StatusError else TextSecondary
    BasicTextField(
        value = value, onValueChange = onChange, enabled = enabled, singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, color = TextPrimary),
        keyboardOptions = KeyboardOptions(imeAction = if (required) ImeAction.Next else ImeAction.Done),
        cursorBrush = SolidColor(Accent), modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
    ) { input ->
        Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Text(title, Modifier.padding(start = 16.dp, bottom = 3.dp), color = tone, style = MaterialTheme.typography.bodySmall)
            Box(Modifier.padding(horizontal = 16.dp)) { input() }
            HorizontalDivider(Modifier.padding(top = 8.dp), color = if (invalid) StatusError else BorderSubtle)
        }
    }
    Text("${value.length}/$limit", Modifier.fillMaxWidth().padding(end = 16.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.End, color = tone, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun ProfileLink(label: Int, modifier: Modifier, enabled: Boolean, onClick: () -> Unit, value: @Composable () -> Unit) {
    val focus = LocalFocusManager.current
    Row(modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button) {
        focus.clearFocus()
        onClick()
    }.heightIn(min = 76.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(label), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            value()
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = TextPrimary, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun ProfilePhotos(banner: String?, avatar: String?, enabled: Boolean, onSave: (ProfileChange) -> Unit) {
    var explain by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val size = (maxWidth * 0.36f).coerceIn(108.dp, 160.dp)
        Box(Modifier.fillMaxWidth().height(size).background(TextMuted.copy(alpha = 0.85f))) {
            if (banner != null) AsyncImage(banner, stringResource(R.string.profile_banner), Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop)
            IconButton(onClick = { explain = true }, enabled = enabled,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 4.dp).testTag("banner_camera")) {
                CameraIcon(stringResource(R.string.profile_banner))
            }
        }
        Box(Modifier.padding(start = 16.dp, top = size / 2)) { AvatarPicker(avatar, size, enabled, onSave) }
    }
    if (explain) {
        AlertDialog(onDismissRequest = { explain = false }, title = { Text(stringResource(R.string.profile_banner)) },
            text = { Text(stringResource(R.string.profile_banner_limit)) },
            confirmButton = { TextButton(onClick = { explain = false }) { Text(stringResource(R.string.close)) } })
    }
}

@Composable
private fun CameraIcon(label: String?) {
    Icon(Icons.Outlined.PhotoCamera, label,
        Modifier.size(34.dp).background(Color.White.copy(alpha = 0.62f), CircleShape).padding(6.dp), tint = Color.Black)
}

@Composable
private fun AvatarPicker(url: String?, size: Dp, enabled: Boolean, onSave: (ProfileChange) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<ByteArray?>(null) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            loading = true
            failed = false
            try {
                preview = avatarJpeg(context, uri)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
            } finally { loading = false }
        }
    }
    val choose = stringResource(R.string.choose_photo)
    Box(Modifier.size(size).clip(CircleShape).background(SurfaceElevated).testTag("avatar_camera")
        .clickable(enabled = enabled && !loading, role = Role.Button, onClickLabel = choose) {
            runCatching { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }.onFailure { failed = true }
        }, contentAlignment = Alignment.Center) {
        AccountAvatar(url, choose, size)
        if (loading) CircularProgressIndicator(color = Accent) else CameraIcon(null)
    }
    if (failed) {
        AlertDialog(onDismissRequest = { failed = false }, text = { Text(stringResource(R.string.photo_failed)) },
            confirmButton = { TextButton(onClick = { failed = false }) { Text(stringResource(R.string.close)) } })
    }
    preview?.let { bytes ->
        AlertDialog(onDismissRequest = { preview = null },
            title = { Text(stringResource(R.string.change_photo)) },
            text = {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    AsyncImage(bytes, null, Modifier.size(132.dp).clip(CircleShape))
                    Text(stringResource(R.string.photo_upload_hint), Modifier.padding(top = 12.dp))
                }
            },
            confirmButton = { TextButton(enabled = enabled, onClick = { preview = null; onSave(ProfileChange.Avatar(bytes)) }) {
                Text(stringResource(R.string.save))
            } },
            dismissButton = { TextButton(onClick = { preview = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Never upload a source URI, EXIF/location data, or full-resolution camera file. */
internal suspend fun avatarJpeg(context: Context, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
    val request = ImageRequest.Builder(context).data(uri).size(1024, 1024).allowHardware(false)
        .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
    val image = checkNotNull(SingletonImageLoader.get(context).execute(request).image)
    val square = ThumbnailUtils.extractThumbnail(image.toBitmap(), 800, 800)
    ByteArrayOutputStream().use { out ->
        check(square.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out))
        out.toByteArray()
    }
}
