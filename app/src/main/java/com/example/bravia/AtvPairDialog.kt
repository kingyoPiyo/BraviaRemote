package com.example.bravia

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

@Composable
fun AtvPairDialog(host: String, onDismiss: () -> Unit, onPaired: () -> Unit) {
    val scope = rememberCoroutineScope()
    val pairing = remember { AtvPairing(host) }
    var phase by remember { mutableStateOf(0) } // 0=接続中/失敗, 1=コード入力
    var code by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("テレビに接続しています…") }
    var busy by remember { mutableStateOf(true) }

    fun begin() {
        busy = true
        phase = 0
        msg = "テレビに接続しています…"
        scope.launch {
            pairing.start()
                .onSuccess {
                    phase = 1
                    msg = "テレビ画面に表示された6桁のコードを入力してください"
                }
                .onFailure { msg = "接続に失敗しました: ${it.message}" }
            busy = false
        }
    }

    fun finish() {
        busy = true
        scope.launch {
            val r = pairing.finish(code)
            if (r.isSuccess) {
                onPaired()
            } else {
                msg = "ペアリング失敗: ${r.exceptionOrNull()?.message}"
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { begin() }
    DisposableEffect(Unit) { onDispose { pairing.close() } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Google TV ペアリング") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(msg, fontSize = 13.sp)
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (phase == 1) {
                    OutlinedTextField(
                        code,
                        { v -> code = v.uppercase().filter { c -> c.isLetterOrDigit() }.take(6) },
                        label = { Text("コード(6桁)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (phase == 0 && !busy) {
                    TextButton(onClick = { begin() }) { Text("再試行") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { finish() }, enabled = phase == 1 && code.length == 6 && !busy) {
                Text("ペアリング")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}
