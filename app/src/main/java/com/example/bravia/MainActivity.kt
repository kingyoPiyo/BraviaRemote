package com.example.bravia

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.bravia.BraviaClient.Code
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** アプリが前面にあるか(電源状態の定期取得を前面のときだけ行うため)。 */
object AppState {
    var resumed by mutableStateOf(false)
}

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        AppState.resumed = true
    }

    override fun onPause() {
        AppState.resumed = false
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AtvTls.init(applicationContext)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { RemoteScreen() }
            }
        }
    }
}

private val PAGE_TITLES = listOf("操作", "チャンネル", "入力・アプリ", "その他")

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
    var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    var keys by remember { mutableStateOf<List<RemoteKey>>(emptyList()) }
    var okLongCode by remember { mutableStateOf(store.okLongCode()) }
    var okLongName by remember { mutableStateOf(store.okLongName()) }
    var showAtvPair by remember { mutableStateOf(false) }
    var showReboot by remember { mutableStateOf(false) }
    var power by remember { mutableStateOf<String?>(null) }
    var atvPaired by remember(tv) { mutableStateOf(tv != null && store.isAtvPaired(tv.host)) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val pagerState = rememberPagerState(pageCount = { PAGE_TITLES.size })
    val client = remember(tv) { tv?.let { BraviaClient(it.host, it.psk, it.cookie) } }

    suspend fun fetchPower() {
        val c = client
        if (c == null) {
            power = null
            return
        }
        c.getPowerStatus()
            .onSuccess { power = it }
            .onFailure { power = if (it.message?.contains("認証") == true) "auth" else "offline" }
    }

    fun reboot() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val c = client
        if (c == null) { showAdd = true; return }
        scope.launch {
            c.reboot()
                .onSuccess { status = "再起動を要求しました。しばらくお待ちください" }
                .onFailure { status = "再起動に失敗: ${it.message}" }
        }
    }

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
                .onSuccess {
                    status = ""
                    // 状態が変わるまで少し待って再確認
                    scope.launch {
                        delay(1500)
                        fetchPower()
                        delay(3500)
                        fetchPower()
                    }
                }
                .onFailure { status = "電源操作失敗: ${it.message}" }
        }
    }

    fun loadApps() {
        val c = client ?: return
        scope.launch {
            c.getApplicationList()
                .onSuccess { apps = it }
                .onFailure { status = "アプリ一覧を取得できません: ${it.message}" }
        }
    }

    fun loadKeys() {
        val c = client ?: return
        scope.launch {
            c.getRemoteKeys()
                .onSuccess { keys = it }
                .onFailure { status = "ボタン一覧を取得できません: ${it.message}" }
        }
    }

    fun launchApp(uri: String) {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        val c = client ?: return
        scope.launch {
            c.launchApp(uri)
                .onSuccess { status = "" }
                .onFailure { status = "アプリ起動失敗: ${it.message}" }
        }
    }

    LaunchedEffect(client) {
        apps = emptyList()
        keys = emptyList()
        loadApps()
        loadKeys()
    }

    fun okLongPress() {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        val t = tv
        if (t != null && atvPaired) {
            scope.launch {
                AtvRemote.longPress(t.host, AtvRemote.KEY_DPAD_CENTER)
                    .onSuccess { status = "" }
                    .onFailure { status = "長押し送信失敗: ${it.message}" }
            }
        } else {
            send(okLongCode)
        }
    }

    LaunchedEffect(tv?.host, atvPaired) {
        val t = tv
        if (t != null && atvPaired) AtvRemote.prepare(t.host)
    }

    // 前面にいる間は5秒ごとに電源状態を確認
    LaunchedEffect(client, AppState.resumed) {
        if (!AppState.resumed) return@LaunchedEffect
        power = null
        while (true) {
            fetchPower()
            delay(5000)
        }
    }

    val onSend: (String) -> Unit = { send(it) }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // ヘッダー: テレビ選択 + 電源状態
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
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
        PowerChip(power)
        }
        if (status.isNotEmpty()) {
            Text(
                status,
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
                modifier = if (status.contains("認証")) Modifier.clickable { showAdd = true } else Modifier
            )
        }

        // ページタブ
        Row(Modifier.fillMaxWidth()) {
            PAGE_TITLES.forEachIndexed { i, title ->
                val selected = pagerState.currentPage == i
                Text(
                    title,
                    modifier = Modifier
                        .weight(1f)
                        .clickable { scope.launch { pagerState.animateScrollToPage(i) } }
                        .padding(vertical = 8.dp),
                    textAlign = TextAlign.Center,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider()

        // ページ本体(左右スワイプ)
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            pageSpacing = 16.dp
        ) { page ->
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Spacer(Modifier.height(2.dp))
                when (page) {
                    0 -> MainPage(onSend, { okLongPress() }, { showReboot = true }) { togglePower() }
                    1 -> ChannelPage(onSend)
                    2 -> InputPage(apps, onSend, { loadApps() }) { launchApp(it) }
                    else -> OtherPage(
                        keys, onSend, okLongName,
                        { k ->
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            store.setOkLong(k.name, k.code)
                            okLongCode = k.code
                            okLongName = k.name
                        },
                        {
                            store.resetOkLong()
                            okLongCode = store.okLongCode()
                            okLongName = store.okLongName()
                        },
                        atvPaired, { showAtvPair = true }
                    ) { loadKeys() }
                }
            }
        }

        // 操作ページ以外では音量バーを常時表示
        if (pagerState.currentPage != 0) {
            QuickVolumeBar(onSend)
        }
    }

    if (showReboot) {
        AlertDialog(
            onDismissRequest = { showReboot = false },
            title = { Text("テレビを再起動") },
            text = { Text("テレビ本体を再起動します。よろしいですか？") },
            confirmButton = {
                TextButton(onClick = { showReboot = false; reboot() }) { Text("再起動") }
            },
            dismissButton = {
                TextButton(onClick = { showReboot = false }) { Text("キャンセル") }
            }
        )
    }

    if (showAtvPair && tv != null) {
        AtvPairDialog(
            host = tv.host,
            onDismiss = { showAtvPair = false },
            onPaired = {
                store.setAtvPaired(tv.host, true)
                atvPaired = true
                showAtvPair = false
            }
        )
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

// ───────── ページ1: 操作 (電源・入力・十字キー・音量/ch) ─────────
@Composable
fun MainPage(
    onSend: (String) -> Unit,
    onOkLong: () -> Unit,
    onPowerLong: () -> Unit,
    onPower: () -> Unit
) {
    BtnRow {
        RemoteButton(
            Modifier.weight(1f), icon = Icons.Default.PowerSettingsNew,
            color = Color(0xFFB3261E), contentColor = Color.White,
            onLongClick = onPowerLong
        ) { onPower() }
        RemoteButton(Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.Input, label = "入力切換") {
            onSend(Code.INPUT)
        }
        RemoteButton(Modifier.weight(1f), label = "画面表示") { onSend(Code.DISPLAY) }
    }
    Spacer(Modifier.height(6.dp))
    // 十字キー 3x3 (純正風: 戻る ↑ ホーム / ← OK → / オプション ↓ 番組表)
    BtnRow {
        RemoteButton(Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.ArrowBack, label = "戻る") {
            onSend(Code.BACK)
        }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.KeyboardArrowUp, repeat = true) {
            onSend(Code.UP)
        }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.Home, label = "ホーム") {
            onSend(Code.HOME)
        }
    }
    BtnRow {
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.KeyboardArrowLeft, repeat = true) {
            onSend(Code.LEFT)
        }
        RemoteButton(
            Modifier.weight(1f), label = "OK", big = true,
            color = Color(0xFF3D5AFE), contentColor = Color.White,
            onLongClick = onOkLong
        ) { onSend(Code.CONFIRM) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.KeyboardArrowRight, repeat = true) {
            onSend(Code.RIGHT)
        }
    }
    BtnRow {
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.MoreVert, label = "オプション") {
            onSend(Code.OPTIONS)
        }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.KeyboardArrowDown, repeat = true) {
            onSend(Code.DOWN)
        }
        RemoteButton(Modifier.weight(1f), label = "番組表") { onSend(Code.EPG) }
    }
    Spacer(Modifier.height(6.dp))
    // 音量 / ミュート / チャンネル
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.VolumeUp, tall = true, repeat = true) {
                onSend(Code.VOL_UP)
            }
            Text("音量", fontSize = 12.sp)
            RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.VolumeDown, tall = true, repeat = true) {
                onSend(Code.VOL_DOWN)
            }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            RemoteButton(
                Modifier.fillMaxWidth(), icon = Icons.Default.VolumeOff, label = "ミュート", tall = true
            ) { onSend(Code.MUTE) }
        }
        Column(
            Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.ExpandLess, tall = true) {
                onSend(Code.CH_UP)
            }
            Text("CH", fontSize = 12.sp)
            RemoteButton(Modifier.fillMaxWidth(), icon = Icons.Default.ExpandMore, tall = true) {
                onSend(Code.CH_DOWN)
            }
        }
    }
}

// ───────── ページ2: チャンネル (放送切替・テンキー1〜12・色ボタン) ─────────
@Composable
fun ChannelPage(onSend: (String) -> Unit) {
    BtnRow {
        RemoteButton(Modifier.weight(1f), label = "地デジ", small = true) { onSend(Code.DIGITAL) }
        RemoteButton(Modifier.weight(1f), label = "BS", small = true) { onSend(Code.BS) }
        RemoteButton(Modifier.weight(1f), label = "CS", small = true) { onSend(Code.CS) }
    }
    for (row in listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9), listOf(10, 11, 12))) {
        BtnRow {
            row.forEach { n ->
                RemoteButton(Modifier.weight(1f), label = "$n", big = true) { onSend(Code.num(n)) }
            }
        }
    }
    BtnRow {
        RemoteButton(Modifier.weight(1f), label = "dボタン", small = true) { onSend(Code.DDATA) }
        RemoteButton(Modifier.weight(1f), label = "字幕", small = true) { onSend(Code.SUBTITLE) }
        RemoteButton(Modifier.weight(1f), label = "番組表", small = true) { onSend(Code.EPG) }
    }
    BtnRow {
        RemoteButton(
            Modifier.weight(1f), label = "青", small = true,
            color = Color(0xFF1565C0), contentColor = Color.White
        ) { onSend(Code.BLUE) }
        RemoteButton(
            Modifier.weight(1f), label = "赤", small = true,
            color = Color(0xFFC62828), contentColor = Color.White
        ) { onSend(Code.RED) }
        RemoteButton(
            Modifier.weight(1f), label = "緑", small = true,
            color = Color(0xFF2E7D32), contentColor = Color.White
        ) { onSend(Code.GREEN) }
        RemoteButton(
            Modifier.weight(1f), label = "黄", small = true,
            color = Color(0xFFF9A825), contentColor = Color.Black
        ) { onSend(Code.YELLOW) }
    }
    BtnRow {
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.ExpandMore, label = "CH −", repeat = true) {
            onSend(Code.CH_DOWN)
        }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.ExpandLess, label = "CH ＋", repeat = true) {
            onSend(Code.CH_UP)
        }
    }
}

// ───────── ページ3: 入力・再生・アプリ ─────────
@Composable
fun InputPage(
    apps: List<AppInfo>,
    onSend: (String) -> Unit,
    onReloadApps: () -> Unit,
    onLaunch: (String) -> Unit
) {
    SectionTitle("入力切換")
    BtnRow {
        RemoteButton(Modifier.weight(1f), label = "HDMI1", small = true) { onSend(Code.HDMI1) }
        RemoteButton(Modifier.weight(1f), label = "HDMI2", small = true) { onSend(Code.HDMI2) }
        RemoteButton(Modifier.weight(1f), label = "HDMI3", small = true) { onSend(Code.HDMI3) }
        RemoteButton(Modifier.weight(1f), label = "HDMI4", small = true) { onSend(Code.HDMI4) }
    }
    BtnRow {
        RemoteButton(Modifier.weight(1f), icon = Icons.AutoMirrored.Filled.Input, label = "入力切換", small = true) {
            onSend(Code.INPUT)
        }
        RemoteButton(Modifier.weight(1f), label = "画面消去", small = true) { onSend(Code.PIC_OFF) }
    }

    SectionTitle("再生")
    BtnRow {
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.SkipPrevious, small = true) { onSend(Code.PREV) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.FastRewind, small = true) { onSend(Code.REWIND) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.PlayArrow, small = true) { onSend(Code.PLAY) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.Pause, small = true) { onSend(Code.PAUSE) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.Stop, small = true) { onSend(Code.STOP) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.FastForward, small = true) { onSend(Code.FORWARD) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.SkipNext, small = true) { onSend(Code.NEXT) }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "アプリ", modifier = Modifier.weight(1f), fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onReloadApps) { Text("更新") }
    }
    if (apps.isEmpty()) {
        Text(
            "アプリ一覧を取得できませんでした。テレビの電源と登録を確認して「更新」を押してください。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    apps.chunked(2).forEach { pair ->
        BtnRow {
            pair.forEach { app ->
                RemoteButton(Modifier.weight(1f), label = app.title, small = true) { onLaunch(app.uri) }
            }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

// ───────── ページ4: レコーダー・その他 (TVが対応する全ボタン) ─────────
@Composable
fun OtherPage(
    keys: List<RemoteKey>,
    onSend: (String) -> Unit,
    okLongName: String,
    onAssign: (RemoteKey) -> Unit,
    onResetOkLong: () -> Unit,
    atvPaired: Boolean,
    onPairAtv: () -> Unit,
    onReload: () -> Unit
) {
    SectionTitle("Google TV 連携 (OK長押し用)")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (atvPaired) "連携済み: OKの長押しを、実際のキー長押しとしてテレビに送ります"
            else "未連携: ペアリングすると、OK長押しが純正リモコンと同じ動作になります",
            modifier = Modifier.weight(1f), fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onPairAtv) { Text(if (atvPaired) "再ペアリング" else "ペアリング") }
    }
    SectionTitle("レコーダー連携・その他")
    BtnRow {
        RemoteButton(Modifier.weight(1f), label = "Syncメニュー", small = true) { onSend(Code.SYNC_MENU) }
        RemoteButton(Modifier.weight(1f), label = "お気に入り", small = true) { onSend(Code.FAVORITES) }
        RemoteButton(Modifier.weight(1f), label = "音声切換", small = true) { onSend(Code.AUDIO) }
    }
    BtnRow {
        RemoteButton(Modifier.weight(1f), label = "ワイド", small = true) { onSend(Code.WIDE) }
        RemoteButton(Modifier.weight(1f), label = "スリープ", small = true) { onSend(Code.SLEEP) }
        RemoteButton(Modifier.weight(1f), label = "ジャンプ", small = true) { onSend(Code.JUMP) }
    }

    var filter by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "OK長押し: $okLongName\n下の一覧でキーを長押しすると割り当てを変更できます",
            modifier = Modifier.weight(1f), fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onResetOkLong) { Text("初期化") }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "このテレビが対応する全ボタン", modifier = Modifier.weight(1f), fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = onReload) { Text("更新") }
    }
    OutlinedTextField(
        filter, { filter = it },
        label = { Text("ボタン名で絞り込み (例: Recorder)") },
        singleLine = true, modifier = Modifier.fillMaxWidth()
    )
    if (keys.isEmpty()) {
        Text(
            "ボタン一覧を取得できませんでした。テレビの電源と登録を確認して「更新」を押してください。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    keys.filter { it.name.contains(filter.trim(), ignoreCase = true) }.chunked(3).forEach { row ->
        BtnRow {
            row.forEach { k ->
                RemoteButton(Modifier.weight(1f), label = k.name, small = true, onLongClick = { onAssign(k) }) {
                    onSend(k.code)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
fun QuickVolumeBar(onSend: (String) -> Unit) {
    BtnRow {
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.VolumeDown, small = true, repeat = true) {
            onSend(Code.VOL_DOWN)
        }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.VolumeOff, small = true) { onSend(Code.MUTE) }
        RemoteButton(Modifier.weight(1f), icon = Icons.Default.VolumeUp, small = true, repeat = true) {
            onSend(Code.VOL_UP)
        }
    }
}

/** テレビの電源状態表示。 */
@Composable
fun PowerChip(state: String?) {
    val (text, color) = when (state) {
        "active" -> "電源ON" to Color(0xFF2E7D32)
        "standby" -> "スタンバイ" to Color(0xFFF9A825)
        "activating" -> "起動中" to Color(0xFF1565C0)
        "auth" -> "認証エラー" to Color(0xFFC62828)
        "offline" -> "通信不可" to Color(0xFF757575)
        else -> "確認中" to Color(0xFF757575)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(10.dp)
                .background(color, CircleShape)
        )
        Spacer(Modifier.width(6.dp))
        Text(text, fontSize = 13.sp)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun BtnRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/**
 * リモコンボタン。通常は「指を離したとき」に1回送信(スワイプ操作で誤送信しない)。
 * repeat=true は長押しで連続送信。
 */
@Composable
fun RemoteButton(
    modifier: Modifier = Modifier,
    label: String? = null,
    icon: ImageVector? = null,
    color: Color = MaterialTheme.colorScheme.surfaceVariant,
    contentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    big: Boolean = false,
    small: Boolean = false,
    tall: Boolean = false,
    repeat: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(onClick)
    val currentLong by rememberUpdatedState(onLongClick)
    var pressed by remember { mutableStateOf(false) }
    val height = when {
        tall -> 64.dp
        small -> 44.dp
        else -> 56.dp
    }
    Surface(
        modifier = modifier
            .height(height)
            .pointerInput(repeat, onLongClick != null) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    try {
                        val slop = viewConfiguration.touchSlop
                        var upped = false
                        val timeoutMs = when {
                            repeat -> 400L
                            onLongClick != null -> 500L
                            else -> Long.MAX_VALUE
                        }
                        val timedOut = withTimeoutOrNull(timeoutMs) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (ch.changedToUp()) { upped = true; break }
                                if (ch.isConsumed || (ch.position - down.position).getDistance() > slop) break
                            }
                        } == null
                        if (timedOut && !repeat) {
                            // OK長押しなど: 長押し専用の動作を1回だけ実行
                            currentLong?.invoke()
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (ch.changedToUp() || ch.isConsumed) break
                            }
                        } else if (timedOut) {
                            // 長押し: 即送信して以降は連続送信
                            current()
                            val job = scope.launch {
                                delay(150)
                                while (true) { current(); delay(150) }
                            }
                            try {
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (ch.changedToUp() || ch.isConsumed) break
                                }
                            } finally {
                                job.cancel()
                            }
                        } else if (upped) {
                            current()
                        }
                    } finally {
                        pressed = false
                    }
                }
            },
        shape = RoundedCornerShape(16.dp),
        color = if (pressed) color.copy(alpha = 0.55f) else color,
        contentColor = contentColor
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (icon != null) Icon(icon, contentDescription = label)
                if (label != null) {
                    Text(
                        label,
                        fontSize = when {
                            big -> 22.sp
                            small -> 12.sp
                            icon != null -> 10.sp
                            else -> 14.sp
                        },
                        fontWeight = if (big) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
