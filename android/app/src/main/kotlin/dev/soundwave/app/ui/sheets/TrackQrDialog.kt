package dev.soundwave.app.ui.sheets

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import dev.soundwave.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun trackQr(link: String): BitMatrix = QRCodeWriter().encode(
    link, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"),
)

@Composable
internal fun TrackQrDialog(link: String, dismiss: () -> Unit) {
    val code by produceState<Result<BitMatrix>?>(null, link) {
        value = withContext(Dispatchers.Default) { runCatching { trackQr(link) } }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.share_qr)) },
        text = {
            val matrix = code?.getOrNull()
            when {
                code == null -> CircularProgressIndicator()
                matrix == null -> Text(stringResource(R.string.share_qr_error))
                else -> Canvas(Modifier.fillMaxWidth().aspectRatio(1f).background(Color.White).testTag("track_qr")) {
                    val step = (size.minDimension / matrix.width).toInt().toFloat()
                    val origin = ((size.minDimension - step * matrix.width) / 2).toInt().toFloat()
                    for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                        if (matrix[x, y]) drawRect(Color.Black, Offset(origin + x * step, origin + y * step), Size(step, step))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) } },
    )
}
