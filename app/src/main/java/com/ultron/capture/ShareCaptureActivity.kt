package com.ultron.capture

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.ultron.capture.data.CaptureResult
import com.ultron.capture.ui.components.UltronCore
import com.ultron.capture.ui.theme.UltronColors
import com.ultron.capture.ui.theme.UltronTheme
import kotlinx.coroutines.launch

/** Receives text from the Android share sheet / text-selection menu and captures it into the vault. */
class ShareCaptureActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as UltronApp).container
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.take(200)
        val initial = SharedTextReader.read(this, intent)

        setContent {
            UltronTheme {
                var text by rememberSaveable { mutableStateOf(initial.orEmpty()) }
                var title by rememberSaveable { mutableStateOf(subject.orEmpty()) }
                var saving by rememberSaveable { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                Surface(color = UltronColors.SurfaceHigh, shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            UltronCore(32.dp, busy = saving)
                            Spacer(Modifier.size(10.dp))
                            Text("Capture to Ultron", style = MaterialTheme.typography.titleLarge)
                        }
                        if (initial == null) Text("No text was shared. Type or paste below.", style = MaterialTheme.typography.bodySmall, color = UltronColors.TextMuted)
                        OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 320.dp).testTag("share_text"), maxLines = 12)
                        OutlinedTextField(title, { title = it.take(200) }, label = { Text("Title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { finish() }) { Text("Cancel") }
                            Button(
                                enabled = text.isNotBlank() && !saving,
                                colors = ButtonDefaults.buttonColors(containerColor = UltronColors.Red),
                                modifier = Modifier.testTag("share_save"),
                                onClick = {
                                    saving = true
                                    scope.launch {
                                        val r = runCatching { container.repository.capture(text, title.ifBlank { null }, captureSource = "SHARE") }
                                        val msg = r.fold({
                                            when (it) {
                                                is CaptureResult.Saved -> if (it.duplicateOf != null) "Saved (looks like a duplicate — check your inbox)" else "Captured to Ultron"
                                                is CaptureResult.Rejected -> it.reason
                                            }
                                        }, { "Could not save: ${it.message}" })
                                        Toast.makeText(this@ShareCaptureActivity, msg, Toast.LENGTH_SHORT).show()
                                        if (r.getOrNull() is CaptureResult.Saved) finish() else saving = false
                                    }
                                },
                            ) {
                                if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Save")
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Extracts shared text from SEND / PROCESS_TEXT intents, including small text attachments. */
object SharedTextReader {
    private const val MAX_STREAM_BYTES = 2_000_000

    fun read(activity: ComponentActivity, intent: Intent): String? {
        val parts = mutableListOf<String>()
        when (intent.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.let(parts::add)
            Intent.ACTION_SEND -> {
                intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let(parts::add)
                streamUri(intent)?.let { uri -> readStream(activity, uri)?.let(parts::add) }
            }
        }
        return parts.map { it.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n\n").ifBlank { null }
    }

    @Suppress("DEPRECATION")
    private fun streamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    private fun readStream(activity: ComponentActivity, uri: Uri): String? = runCatching {
        val type = activity.contentResolver.getType(uri).orEmpty()
        if (type.isNotEmpty() && !type.startsWith("text/") && type != "application/json") return null
        activity.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readNBytesCompat(MAX_STREAM_BYTES + 1)
            if (bytes.size > MAX_STREAM_BYTES) null else String(bytes, Charsets.UTF_8)
        }
    }.getOrNull()

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < limit) {
            val n = read(buf, 0, minOf(buf.size, limit - total))
            if (n < 0) break
            out.write(buf, 0, n); total += n
        }
        return out.toByteArray()
    }
}
