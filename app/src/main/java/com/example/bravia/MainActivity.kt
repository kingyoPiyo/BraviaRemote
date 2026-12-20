package com.example.bravia

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Input
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { RemoteScreen() }
            }
        }
    }
}

@Composable
fun RemoteScreen() {
    val ctx = LocalContext.current
    val store = remember { TvStore(ctx) }
    var tvs by remember { mutableStateOf(store.load()) }
    var selectedId by remember { mutableStateOf(store.selectedId()) }
    val tv = tvs.firstOrNull { it.id == selectedId } ?: tvs.firstOrNull()
    var showAdd by remember { mutableStateOf(tvs.isEmpty()) }
    var menuOpen by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val client = remember(tv) { tv?.let { BraviaClient(it.host, it.psk, it.cookie) } }

    fun send(code: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (client == null) { showAdd = true; return }
        scope.launch {
            client.sendIrcc(code)
                .onSuccess { status = "" }
                .onFailure { status = "送信失敗: ${it.message}" }
        }
    }

    fun togglePower() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (client == null) { showAdd = true; return }
        scope.launch {
            client.togglePower()
                .onSuccess { status = "" }
                .onFailure { status = "電源操作失敗: ${it.message}" }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // ヘッダー: テレビ選択
        Box {
            TextButton(onClick = { menuOpen = true }) {
                Text(tv?.name ?: "テレビ未登録", style = MaterialTheme.typography.titleMedium)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                tvs.forEach { t ->
                    DropdownMenuItem(
                        text = { Text("${t.name} (${t.host})") },
                        onClick = {
                            selectedId = t.id
                            store.select(t.id)
                            status = ""
                            menuOpen = false
                        }
                    )
                }
                DropdownMenuItem(
                    text = { Text("テレビを追加") },
                    leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                    onClick = { menuOpen = false; showAdd = true }
                )
                if (tv != null) {
                    DropdownMenuItem(
                        text = { Text("このテレビを削除") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            tvs = tvs.filter { it.id != tv.id }
                            store.save(tvs)
                            selectedId = tvs.firstOrNull()?.id
                            store.select(selectedId)
                            if (tvs.isEmpty()) showAdd = true
                        }
                    )
                }
            }
        }
        if (status.isNotEmpty()) {
            Text(
                status,
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                modifier = if (status.contains("認証")) Modifier.clickable { showAdd = true } else Modifier
            )
        }

        // 電源 / 入力切替 / ミュート
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.PowerSettingsNew,
                color = Color(0xFFB3261E)) { togglePower() }
            RemoteButton(Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.Input, label = "入力切替") {
                send(BraviaClient.Code.INPUT)
            }
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.VolumeOff, label = "ミュート") {
                send(BraviaClient.Code.MUTE)
            }
        }

        // HDMI直接切替
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "HDMI1" to BraviaClient.Code.HDMI1, "HDMI2" to BraviaClient.Code.HDMI2,
                "HDMI3" to BraviaClient.Code.HDMI3, "HDMI4" to BraviaClient.Code.HDMI4
            ).forEach { (name, code) ->
                RemoteButton(Modifier.weight(1f), label = name, small = true) { send(code) }
            }
        }

        // テンキー 1〜12 (10 は 0 キーと同じコード)
        for (row in listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9), listOf(10, 11, 12))) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { n ->
                    RemoteButton(Modifier.weight(1f), label = "$n", big = true) {
                        send(BraviaClient.Code.num(n))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(Modifier.weight(1f), label = "情報") { send(BraviaClient.Code.DISPLAY) }
            RemoteButton(Modifier.weight(1f), label = "番組表") { send(BraviaClient.Code.GUIDE) }
        }

        // 音量 / 十字キー / チャンネル
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.VolumeUp, repeat = true,
                    tall = true) { send(BraviaClient.Code.VOL_UP) }
                Text("音量", fontSize = 12.sp)
                RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.VolumeDown, repeat = true,
                    tall = true) { send(BraviaClient.Code.VOL_DOWN) }
            }
            Column(Modifier.weight(2.2f), verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                RemoteButton(Modifier.width(80.dp), icon = Icons.Default.KeyboardArrowUp, repeat = true) {
                    send(BraviaClient.Code.UP)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RemoteButton(Modifier.width(72.dp), icon = Icons.Default.KeyboardArrowLeft, repeat = true) {
                        send(BraviaClient.Code.LEFT)
                    }
                    RemoteButton(Modifier.width(72.dp), label = "OK", color = Color(0xFF3D5AFE)) {
                        send(BraviaClient.Code.CONFIRM)
                    }
                    RemoteButton(Modifier.width(72.dp), icon = Icons.Default.KeyboardArrowRight, repeat = true) {
                        send(BraviaClient.Code.RIGHT)
                    }
                }
                RemoteButton(Modifier.width(80.dp), icon = Icons.Default.KeyboardArrowDown, repeat = true) {
                    send(BraviaClient.Code.DOWN)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.ExpandLess, tall = true) {
                    send(BraviaClient.Code.CH_UP)
                }
                Text("CH", fontSize = 12.sp)
                RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.ExpandMore, tall = true) {
                    send(BraviaClient.Code.CH_DOWN)
                }
            }
        }

        // 戻る / ホーム / オプション
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteButton(Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.ArrowBack, label = "戻る") {
                send(BraviaClient.Code.BACK)
            }
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.Home, label = "ホーム") {
                send(BraviaClient.Code.HOME)
            }
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.MoreVert, label = "オプション") {
                send(BraviaClient.Code.OPTIONS)
            }
        }

        // 再生コントロール
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.FastRewind, small = true) { send(BraviaClient.Code.REWIND) }
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.PlayArrow, small = true) { send(BraviaClient.Code.PLAY) }
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.Pause, small = true) { send(BraviaClient.Code.PAUSE) }
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.Stop, small = true) { send(BraviaClient.Code.STOP) }
            RemoteButton(Modifier.weight(1f), icon = Icons.Default.FastForward, small = true) { send(BraviaClient.Code.FORWARD) }
        }
    }

    if (showAdd) {
        AddTvDialog(
            canDismiss = tvs.isNotEmpty(),
            onDismiss = { showAdd = false },
            onAdded = { newTv ->
                tvs = tvs.filter { it.host != newTv.host } + newTv
                store.save(tvs)
                store.select(newTv.id)
                selectedId = newTv.id
                status = ""
                showAdd = false
            }
        )
    }
}

@Composable
fun RemoteButton(
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    color: Color = MaterialTheme.colorScheme.surfaceVariant,
    big: Boolean = false,
    small: Boolean = false,
    tall: Boolean = false,
    repeat: Boolean = false,
    onClick: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(onClick)
    val height = when {
        tall -> 64.dp
        small -> 44.dp
        else -> 56.dp
    }
    Surface(
        modifier = modifier
            .height(height)
            .pointerInput(repeat) {
                detectTapGestures(onPress = {
                    current()
                    if (repeat) {
                        val job = scope.launch {
                            delay(400)
                            while (true) { current(); delay(150) }
                        }
                        tryAwaitRelease()
                        job.cancel()
                    } else {
                        tryAwaitRelease()
                    }
                })
            },
        shape = RoundedCornerShape(16.dp),
        color = color
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (icon != null) Icon(icon, contentDescription = label)
                if (label != null) {
                    Text(
                        label,
                        fontSize = when { big -> 22.sp; small -> 12.sp; icon != null -> 10.sp; else -> 14.sp },
                        fontWeight = if (big) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}
