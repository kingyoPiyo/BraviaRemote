package com.example.bravia

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun AddTvDialog(canDismiss: Boolean, onDismiss: () -> Unit, onAdded: (Tv) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { TvStore(ctx) }
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Found>>(emptyList()) }
    var host by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var psk by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var pinRequested by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }

    fun scan() {
        scanning = true
        msg = ""
        scope.launch {
            found = Discovery.discover(ctx)
            scanning = false
            if (found.isEmpty()) {
                msg = "テレビが見つかりませんでした。IPアドレスを手入力してください"
            } else if (found.size == 1 && host.isBlank()) {
                host = found[0].host
                name = found[0].name
            }
        }
    }
    LaunchedEffect(Unit) { scan() }

    suspend fun resolvedName(h: String): String = name.ifBlank { BraviaClient.info(h) ?: "BRAVIA" }

    fun registerPsk() {
        busy = true
        msg = ""
        scope.launch {
            val h = host.trim()
            val k = psk.trim()
            val r = BraviaClient(h, k, null).getPowerStatus()
            if (r.isSuccess) {
                onAdded(Tv(UUID.randomUUID().toString(), resolvedName(h), h, k, null))
            } else {
                msg = "登録失敗: ${r.exceptionOrNull()?.message}"
            }
            busy = false
        }
    }

    fun requestPin() {
        busy = true
        msg = ""
        scope.launch {
            val h = host.trim()
            val r = BraviaClient.requestPin(h, store.clientId())
            if (r.isSuccess) {
                val cookie = r.getOrNull()
                if (cookie != null) {
                    onAdded(Tv(UUID.randomUUID().toString(), resolvedName(h), h, null, cookie))
                } else {
                    pinRequested = true
                    msg = "テレビ画面に表示された数字(PIN)を入力してください"
                }
            } else {
                msg = "PIN要求に失敗: ${r.exceptionOrNull()?.message}"
            }
            busy = false
        }
    }

    fun confirmPin() {
        busy = true
        msg = ""
        scope.launch {
            val h = host.trim()
            val r = BraviaClient.confirmPin(h, store.clientId(), pin.trim())
            val cookie = r.getOrNull()
            if (cookie != null) {
                onAdded(Tv(UUID.randomUUID().toString(), resolvedName(h), h, null, cookie))
            } else {
                msg = "PINが違うか登録に失敗しました: ${r.exceptionOrNull()?.message}"
            }
            busy = false
        }
    }

    AlertDialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        title = { Text("テレビを追加") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("同じネットワークのテレビ", Modifier.weight(1f), fontSize = 13.sp)
                    if (scanning) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(onClick = { scan() }) { Text("再検索") }
                    }
                }
                found.forEach { f ->
                    OutlinedButton(
                        onClick = { host = f.host; name = f.name; pinRequested = false; msg = "" },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("${f.name}  (${f.host})") }
                }
                OutlinedTextField(
                    host, { host = it; pinRequested = false },
                    label = { Text("IPアドレス") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    name, { name = it },
                    label = { Text("名前(任意)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider()
                Text("方法1: PINで登録", fontSize = 13.sp)
                if (!pinRequested) {
                    Button(
                        onClick = { requestPin() },
                        enabled = host.isNotBlank() && !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("テレビにPINを表示") }
                } else {
                    OutlinedTextField(
                        pin, { pin = it },
                        label = { Text("PIN") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { confirmPin() },
                        enabled = pin.isNotBlank() && !busy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("PINで登録") }
                }
                Text("方法2: 事前共有キー(PSK)で登録", fontSize = 13.sp)
                OutlinedTextField(
                    psk, { psk = it },
                    label = { Text("PSK") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = { registerPsk() },
                    enabled = host.isNotBlank() && psk.isNotBlank() && !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("PSKで登録") }
                if (msg.isNotEmpty()) {
                    Text(msg, fontSize = 12.sp, color = MaterialTheme.colorScheme.tertiary)
                }
            }
        },
        confirmButton = {
            if (canDismiss) TextButton(onClick = onDismiss) { Text("閉じる") }
        }
    )
}
