package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.soundwave.app.R
import dev.soundwave.app.ui.theme.BorderSubtle
import dev.soundwave.app.ui.theme.SurfaceBase
import dev.soundwave.app.ui.theme.TextPrimary
import dev.soundwave.app.ui.theme.TextSecondary

internal fun Int.hexRgb(): String = (this and 0xFFFFFF).toString(16).padStart(6, '0').uppercase()

private fun String.parseRgb(): Int? =
    if (length == 6 && all { it in '0'..'9' || it in 'A'..'F' }) toInt(16) else null

@Composable
internal fun CustomAccentDialog(initialRgb: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    val initial = remember(initialRgb) { FloatArray(3).also { android.graphics.Color.colorToHSV(initialRgb, it) } }
    var hue by rememberSaveable { mutableFloatStateOf(initial[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(initial[1]) }
    var brightness by rememberSaveable { mutableFloatStateOf(initial[2]) }
    var hex by rememberSaveable { mutableStateOf(initialRgb.hexRgb()) }
    val rgb = hex.parseRgb()
    val preview = Color.hsv(hue, saturation, brightness)

    fun editHex(input: String) {
        // Keep one extra character as an invalid sentinel, never a valid truncated prefix.
        val raw = input.trim().removePrefix("#")
        hex = raw.take(7).map { if (it in 'a'..'f') it.uppercaseChar() else it }.joinToString("")
        val parsed = hex.parseRgb() ?: return
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(parsed, hsv)
        // Hue is undefined for gray; preserve the last choice until saturation increases.
        if (hsv[1] > 0f) hue = hsv[0]
        saturation = hsv[1]
        brightness = hsv[2]
    }

    fun updateHex() {
        hex = Color.hsv(hue, saturation, brightness).toArgb().hexRgb()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceBase,
        shape = RoundedCornerShape(18.dp),
        title = { Text(stringResource(R.string.accent_custom), color = TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val shape = RoundedCornerShape(12.dp)
                    Box(Modifier.size(52.dp).background(preview, shape).border(1.dp, BorderSubtle, shape))
                    OutlinedTextField(
                        value = hex,
                        onValueChange = ::editHex,
                        modifier = Modifier.weight(1f),
                        label = { Text("HEX") },
                        prefix = { Text("#") },
                        singleLine = true,
                        isError = rgb == null,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(onDone = { rgb?.let(onSave) }),
                    )
                }
                if (rgb == null) {
                    Text(stringResource(R.string.color_invalid), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                }
                val hueColor = Color.hsv(hue, 1f, 1f)
                ColorSlider(stringResource(R.string.color_hue), hue / 360f, hueColor,
                    listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)) {
                    hue = it * 360f
                    updateHex()
                }
                val saturated = Color.hsv(hue, saturation, 1f)
                ColorSlider(stringResource(R.string.color_saturation), saturation, saturated, listOf(Color.White, hueColor)) {
                    saturation = it
                    updateHex()
                }
                ColorSlider(stringResource(R.string.color_brightness), brightness, preview, listOf(Color.Black, saturated)) {
                    brightness = it
                    updateHex()
                }
                Text(stringResource(R.string.color_contrast), style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
        },
        confirmButton = {
            TextButton(onClick = { rgb?.let(onSave) }, enabled = rgb != null) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = TextSecondary) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorSlider(label: String, value: Float, thumb: Color, gradient: List<Color>, onChange: (Float) -> Unit) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge, color = TextPrimary)
        Slider(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            track = {
                Box(Modifier.fillMaxWidth().height(14.dp).background(Brush.horizontalGradient(gradient), CircleShape)
                    .border(1.dp, BorderSubtle, CircleShape))
            },
            thumb = {
                Box(Modifier.size(26.dp).background(thumb, CircleShape).border(3.dp, Color.White, CircleShape)
                    .border(1.dp, Color.Black.copy(alpha = 0.4f), CircleShape))
            },
        )
    }
}
