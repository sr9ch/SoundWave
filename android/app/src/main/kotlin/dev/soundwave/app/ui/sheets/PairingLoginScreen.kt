package dev.soundwave.app.ui.sheets

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.soundwave.app.R
import dev.soundwave.app.data.WebMutationClient
import dev.soundwave.app.data.sessionValue
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.theme.Accent
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.StatusError
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject

/**
 * One-time sign-in without a WebView: SoundCloud shows a short code on the
 * activation page, the app exchanges it for its own mobile token and remembers it.
 */
@Composable
fun PairingLoginScreen(
    onMobileToken: (String) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val resources = LocalResources.current
    val focusManager = LocalFocusManager.current
    var code by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf(resources.getString(R.string.creating_code)) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        focusManager.clearFocus()
        code = null
        error = null
        copied = false
        busy = true
        status = resources.getString(R.string.creating_code)
        val created = runCatching { WebMutationClient.createPairingCode() }.getOrElse { failure ->
            if (failure is CancellationException) throw failure
            error = resources.getString(R.string.no_connection)
            busy = false
            return@LaunchedEffect
        }
        if (!created.ok) {
            error = resources.getString(R.string.response_status, created.status)
            busy = false
            return@LaunchedEffect
        }
        val json = runCatching { JSONObject(created.body) }.getOrNull()
        val pairCode = json?.sessionValue("code")
        val pollToken = json?.sessionValue("poll_token")
        val interval = json?.optString("poll_interval_seconds")?.toLongOrNull() ?: 3L
        if (pairCode == null || pollToken == null) {
            error = resources.getString(R.string.invalid_response)
            busy = false
            return@LaunchedEffect
        }
        code = pairCode
        busy = false
        status = resources.getString(R.string.wait_website)
        while (isActive) {
            delay(interval.coerceIn(2L, 10L) * 1000L)
            val polled = runCatching { WebMutationClient.pollPairingCode(pairCode, pollToken) }.getOrNull()
            if (polled == null) {
                status = resources.getString(R.string.no_response)
                continue
            }
            if (!polled.ok) {
                error = resources.getString(R.string.code_status, polled.status)
                if (polled.status in 400..499 && polled.status != 429) {
                    busy = false
                    return@LaunchedEffect
                }
                continue
            }
            error = null
            val state = runCatching { JSONObject(polled.body).optString("status") }.getOrDefault("")
            when (state) {
                "activated" -> {
                    status = resources.getString(R.string.code_confirmed)
                    val exchanged = runCatching {
                        WebMutationClient.exchangePairing(pairCode, pollToken)
                    }.getOrNull()
                    if (exchanged == null || !exchanged.ok) {
                        error = resources.getString(R.string.code_failed, exchanged?.let { ": ${it.status}" }.orEmpty())
                        busy = false
                        return@LaunchedEffect
                    }
                    val token = runCatching {
                        JSONObject(exchanged.body).getJSONObject("session").sessionValue("access_token")
                    }.getOrNull()
                    if (token.isNullOrBlank()) {
                        error = resources.getString(R.string.no_token)
                        busy = false
                        return@LaunchedEffect
                    }
                    status = resources.getString(R.string.done)
                    onMobileToken(token)
                    return@LaunchedEffect
                }
                "expired" -> {
                    error = resources.getString(R.string.code_expired)
                    busy = false
                    return@LaunchedEffect
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgCanvas)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_stat_soundwave), "SoundWave", Modifier.size(44.dp), tint = Accent)
            TextButton(onClick = onClose) {
                Text(resources.getString(R.string.skip), color = TextPrimary)
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = resources.getString(R.string.login_title),
            style = MaterialTheme.typography.headlineLarge,
            color = TextPrimary,
        )
        Text(
            text = resources.getString(R.string.login_instructions),
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary,
        )
        if (code == null && error == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = Accent, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                Text(text = status, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
        } else if (code != null) {
            val formattedCode = code.orEmpty()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = resources.getString(R.string.activation_code),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                    letterSpacing = 1.6.sp,
                )
                Text(
                    text = formattedCode,
                    color = TextPrimary,
                    fontSize = if (formattedCode.length > 6) 26.sp else 34.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    textAlign = TextAlign.Center,
                )
                SecondaryButton(
                    text = if (copied) resources.getString(R.string.copied) else resources.getString(R.string.copy_code),
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("SoundCloud code", code.orEmpty())
                        clip.description.extras = PersistableBundle().apply {
                            val sensitive = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ClipDescription.EXTRA_IS_SENSITIVE
                            } else "android.content.extra.IS_SENSITIVE"
                            putBoolean(sensitive, true)
                        }
                        clipboard.setPrimaryClip(clip)
                        copied = true
                    },
                    icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                )
            }

            PrimaryButton(
                text = resources.getString(R.string.open_activation),
                icon = Icons.Rounded.OpenInBrowser,
                onClick = {
                    try {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                "https://secure.soundcloud.com/activate/${code.orEmpty()}".toUri(),
                            ),
                        )
                    } catch (_: ActivityNotFoundException) {
                        error = resources.getString(R.string.no_browser)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (error == null) {
                    CircularProgressIndicator(
                        color = Accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                }
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                )
            }
        }

        error?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodyMedium,
                color = StatusError,
            )
        }

        if (!busy && (code == null || error != null)) {
            SecondaryButton(
                text = resources.getString(R.string.create_new_code),
                icon = Icons.Rounded.Refresh,
                onClick = { attempt++ },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
