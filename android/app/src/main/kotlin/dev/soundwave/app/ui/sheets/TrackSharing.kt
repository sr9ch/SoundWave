package dev.soundwave.app.ui.sheets

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.soundwave.app.R
import dev.soundwave.app.ui.openSoundCloudTrack
import dev.soundwave.app.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun Context.tryOpen(intent: Intent) = runCatching { startActivity(intent) }.isSuccess

private fun Context.copyLink(link: String, label: String, copied: String, failed: String) {
    val ok = runCatching {
        checkNotNull(getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText(label, link))
    }.isSuccess
    Toast.makeText(this, if (ok) copied else failed, Toast.LENGTH_SHORT).show()
}

@Composable
internal fun ShareTargets(link: String) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val shareTitle = stringResource(R.string.share_track)
    val failed = stringResource(R.string.share_failed)
    val scope = rememberCoroutineScope()
    var showQr by rememberSaveable(link) { mutableStateOf(false) }
    fun share(app: String? = null) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        if (app != null && context.tryOpen(Intent(send).setPackage(app))) return
        if (!context.tryOpen(Intent.createChooser(send, shareTitle))) {
            Toast.makeText(context, failed, Toast.LENGTH_SHORT).show()
        }
    }
    fun sms(number: String = "") {
        val intent = Intent(Intent.ACTION_SENDTO, "smsto:${Uri.encode(number)}".toUri()).putExtra("sms_body", link)
        if (!context.tryOpen(intent)) share()
    }
    // The system picker grants temporary access to one phone number. No contact list or history is stored.
    val contact = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                val number = withContext(Dispatchers.IO) {
                    runCatching {
                        if (uri.scheme != "content" || uri.authority != Phone.CONTENT_URI.authority) return@runCatching null
                        context.contentResolver.query(uri, arrayOf(Phone.NUMBER), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                    }.getOrNull()
                }
                sms(number.orEmpty())
            }
        }
    }
    ShareHeading(stringResource(R.string.send_to), Modifier.padding(top = 22.dp, bottom = 18.dp))
    Box(Modifier.padding(start = 8.dp)) {
        ShareButton(stringResource(R.string.choose_recipient), stringResource(R.string.share_contact),
            onClick = {
                runCatching { contact.launch(Intent(Intent.ACTION_PICK, Phone.CONTENT_URI)) }.onFailure { sms() }
            }) { Icon(Icons.Outlined.PersonAddAlt, null) }
    }
    ShareHeading(stringResource(R.string.share_label), Modifier.padding(top = 16.dp, bottom = 18.dp))
    LazyRow(Modifier.fillMaxWidth().testTag("track_share"), contentPadding = PaddingValues(
        start = 8.dp, end = 8.dp, bottom = 16.dp,
    )) {
        item {
            ShareButton(stringResource(R.string.share_message), shareTitle, onClick = { share() }) {
                Icon(painterResource(R.drawable.ic_message), null)
            }
        }
        item {
            ShareButton(stringResource(R.string.share_link), stringResource(R.string.copy_link), onClick = {
                context.copyLink(link, shareTitle, resources.getString(R.string.link_copied), failed)
            }) { Icon(painterResource(R.drawable.ic_copy_link), null) }
        }
        item {
            ShareButton("SMS", onClick = { sms() }) { Icon(painterResource(R.drawable.ic_sms), null) }
        }
        item {
            ShareButton("X", background = Color.Black, onClick = { share("com.twitter.android") }) {
                Icon(painterResource(R.drawable.ic_x_share), null, tint = Color.White)
            }
        }
        item {
            ShareButton("Telegram", background = Color(0xFF229ED9), onClick = { share("org.telegram.messenger") }) {
                Icon(painterResource(R.drawable.ic_telegram), null, tint = Color.White)
            }
        }
        item {
            ShareButton(stringResource(R.string.share_qr), onClick = { showQr = true }) {
                Icon(Icons.Outlined.QrCode, null)
            }
        }
        item {
            ShareButton("SoundCloud", stringResource(R.string.open_soundcloud), onClick = {
                context.openSoundCloudTrack(link, resources)
            }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null) }
        }
    }
    if (showQr) TrackQrDialog(link) { showQr = false }
}

@Composable
private fun ShareHeading(label: String, modifier: Modifier) {
    Text(label, modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall,
        color = TextPrimary.copy(alpha = .75f), fontWeight = FontWeight.Bold, letterSpacing = .75.sp)
}

@Composable
private fun ShareButton(
    label: String,
    actionLabel: String = label,
    background: Color = TextPrimary.copy(alpha = .12f),
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(Modifier.widthIn(min = 64.dp).clickable(onClickLabel = actionLabel, role = Role.Button, onClick = onClick)
        .padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(48.dp).background(background, CircleShape), contentAlignment = Alignment.Center) { icon() }
        Text(label, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, maxLines = 1)
    }
}

@Composable
internal fun ReportTrackDialog(link: String, dismiss: () -> Unit) {
    val context = LocalContext.current
    val res = LocalResources.current
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.report_track)) },
        text = { Text(stringResource(R.string.report_track_hint)) },
        dismissButton = {
            TextButton(onClick = {
                context.copyLink(link, res.getString(R.string.share_track), res.getString(R.string.link_copied),
                    res.getString(R.string.share_failed))
            }) { Text(stringResource(R.string.copy_link)) }
        },
        confirmButton = {
            TextButton(onClick = {
                val support = "https://help.soundcloud.com/hc/en-us/requests/new".toUri()
                if (context.tryOpen(Intent(Intent.ACTION_VIEW, support))) dismiss()
                else Toast.makeText(context, res.getString(R.string.install_browser), Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.report_open)) }
        },
    )
}
