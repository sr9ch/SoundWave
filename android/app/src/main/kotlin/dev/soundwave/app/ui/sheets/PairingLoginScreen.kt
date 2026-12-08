package dev.soundwave.app.ui.sheets

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.soundwave.app.data.WebMutationClient
import dev.soundwave.app.ui.components.PrimaryButton
import dev.soundwave.app.ui.components.SecondaryButton
import dev.soundwave.app.ui.theme.AccentOrange
import dev.soundwave.app.ui.theme.BgCanvas
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.StatusError
import dev.soundwave.app.ui.theme.SurfaceElevated
import dev.soundwave.app.ui.theme.TextMuted
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary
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
    var code by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Создаём код…") }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        code = null
        error = null
        copied = false
        busy = true
        status = "Создаём код…"
        val created = runCatching { WebMutationClient.createPairingCode() }.getOrElse { failure ->
            error = failure.message ?: "нет связи с SoundCloud"
            busy = false
            return@LaunchedEffect
        }
        if (!created.ok) {
            error = "SoundCloud ответил ${created.status}"
            busy = false
            return@LaunchedEffect
        }
        val json = runCatching { JSONObject(created.body) }.getOrNull()
        val pairCode = json?.optString("code")?.takeIf { it.isNotBlank() }
        val pollToken = json?.optString("poll_token")?.takeIf { it.isNotBlank() }
        val interval = json?.optString("poll_interval_seconds")?.toLongOrNull() ?: 3L
        if (pairCode == null || pollToken == null) {
            error = "Не удалось разобрать ответ SoundCloud"
            busy = false
            return@LaunchedEffect
        }
        code = pairCode
        busy = false
        status = "Ждём подтверждения на сайте…"
        while (isActive) {
            delay(interval.coerceIn(2L, 10L) * 1000L)
            val polled = runCatching { WebMutationClient.pollPairingCode(pairCode, pollToken) }.getOrNull()
            if (polled == null) {
                status = "Нет ответа, пробуем снова…"
                continue
            }
            if (!polled.ok) {
                error = "Проверка кода: ${polled.status}"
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
                    status = "Код подтверждён, получаем токен…"
                    val exchanged = runCatching {
                        WebMutationClient.exchangePairing(pairCode, pollToken)
                    }.getOrNull()
                    if (exchanged == null || !exchanged.ok) {
                        error = "Обмен кода не удался${exchanged?.let { ": ${it.status}" } ?: ""}"
                        busy = false
                        return@LaunchedEffect
                    }
                    val token = runCatching {
                        JSONObject(exchanged.body).getJSONObject("session").getString("access_token")
                    }.getOrNull()
                    if (token.isNullOrBlank()) {
                        error = "SoundCloud не вернул токен"
                        busy = false
                        return@LaunchedEffect
                    }
                    status = "Готово"
                    onMobileToken(token)
                    return@LaunchedEffect
                }
                "expired" -> {
                    error = "Код истёк. Создай новый."
                    busy = false
                    return@LaunchedEffect
                }
            }
        }
    }

    val cardShape = RoundedCornerShape(16.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Вход в SoundCloud",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Страница откроется с кодом — вход подтвердится автоматически",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
            TextButton(onClick = onClose) {
                Text("Пропустить", color = TextSecondary)
            }
        }

        Spacer(Modifier.height(4.dp))

        if (code == null && error == null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceElevated, cardShape)
                    .border(0.75.dp, BorderSubtle, cardShape)
                    .padding(vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = AccentOrange, strokeWidth = 2.5.dp, modifier = Modifier.size(32.dp))
                Text(text = status, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
        } else if (code != null) {
            val formattedCode = code.orEmpty().chunked(1).joinToString(" ")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceElevated, cardShape)
                    .border(0.75.dp, BorderSubtle, cardShape)
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "КОД ДЛЯ АКТИВАЦИИ",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted,
                    letterSpacing = 1.6.sp,
                )
                Text(
                    text = formattedCode,
                    color = AccentOrange,
                    fontSize = 38.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp,
                    textAlign = TextAlign.Center,
                )
                SecondaryButton(
                    text = if (copied) "Скопировано" else "Скопировать код",
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("SoundCloud code", code.orEmpty()))
                        copied = true
                    },
                    icon = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                )
            }

            PrimaryButton(
                text = "Открыть страницу активации",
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
                        error = "Браузер не найден — скопируй код и открой soundcloud.com/activate на другом устройстве"
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = "После подтверждения на сайте приложение авторизуется автоматически. Если код не подставился сам, введи его вручную.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (error == null) {
                    CircularProgressIndicator(
                        color = AccentOrange,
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
                text = "Создать новый код",
                icon = Icons.Rounded.Refresh,
                onClick = { attempt++ },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
