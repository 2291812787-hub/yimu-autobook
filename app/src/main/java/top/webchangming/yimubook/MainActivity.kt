package top.webchangming.yimubook

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme { Surface(Modifier.fillMaxSize()) { MainScreen(this) } }
        }
    }
}

private fun a11yEnabled(ctx: android.content.Context): Boolean {
    val flat = Settings.Secure.getString(
        ctx.contentResolver, "enabled_accessibility_services") ?: return false
    return flat.split(':').any { it.contains(ctx.packageName) }
}

private fun notifAccess(ctx: android.content.Context): Boolean {
    val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
    return flat.split(':').any { it.startsWith(ctx.packageName) }
}

@Composable
fun MainScreen(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var urlText by remember { mutableStateOf(McpConfig.url(activity)) }
    var tokenText by remember { mutableStateOf(McpConfig.token(activity)) }
    var mcpOk by remember { mutableStateOf<Boolean?>(null) }
    var mcpMsg by remember { mutableStateOf("检测中…") }
    var granted by remember { mutableStateOf(notifAccess(activity)) }
    var a11yOn by remember { mutableStateOf(a11yEnabled(activity)) }
    var a11yHits by remember { mutableStateOf(ScreenReaderService.hitCount) }
    var a11yLast by remember { mutableStateOf(ScreenReaderService.lastDetailText) }
    var scanRes by remember { mutableStateOf(ScanAction.lastResult) }
    var volStat by remember { mutableStateOf(VolumeKeyWatcher.lastTrigger) }
    var canOverlay by remember { mutableStateOf(android.provider.Settings.canDrawOverlays(activity)) }
    var lastResult by remember { mutableStateOf(AutoBook.lastResult) }
    var detail by remember { mutableStateOf(AutoBook.lastDetail) }
    var signals by remember { mutableStateOf(listOf<String>()) }
    var pending by remember { mutableStateOf(AutoBook.pendingCount) }
    var scanStatus by remember { mutableStateOf(OrderScanner.lastStatus) }
    var scanFiles by remember { mutableStateOf(0) }
    var written by remember { mutableStateOf(0) }

    fun probe() = scope.launch {
        mcpMsg = "探测中…"
        val r = withContext(Dispatchers.IO) {
            // 先自动找可用地址，找不到再用保存的
            val found = McpClient.discover(activity)
            if (found != null) {
                found.first.probe()
            } else {
                McpClient(baseUrl = McpConfig.url(activity), token = McpConfig.token(activity)).probe()
            }
        }
        mcpOk = r.ok
        mcpMsg = r.message.lines().take(2).joinToString("\n")
        urlText = McpConfig.url(activity)
        if (r.ok) withContext(Dispatchers.IO) { AutoBook.flushPending() }
    }

    LaunchedEffect(Unit) {
        // 确保悬浮球在运行时存在
        (activity.application as? App)?.let { app ->
            if (App.ball == null) runCatching { App.startBall() }
        }
        OrderScanner.start()
        probe()
        while (true) {
            granted = notifAccess(activity)
            a11yOn = a11yEnabled(activity)
            a11yHits = ScreenReaderService.hitCount
            a11yLast = ScreenReaderService.lastDetailText
            scanRes = ScanAction.lastResult
            volStat = VolumeKeyWatcher.lastTrigger
            canOverlay = android.provider.Settings.canDrawOverlays(activity)
            lastResult = AutoBook.lastResult
            detail = AutoBook.lastDetail
            signals = BillListenerService.recent.toList()
            pending = AutoBook.pendingCount
            scanStatus = OrderScanner.lastStatus
            scanFiles = OrderScanner.scannedFiles
            written = AutoBook.writtenCount
            delay(1500)
        }
    }

    val c = MaterialTheme.colorScheme

    Column(
        Modifier.fillMaxSize().padding(18.dp).verticalScroll(rememberScrollState())
    ) {
        Text("一木自动记账", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("无障碍识别 · 淘宝收银台 / 订单页", fontSize = 11.sp, color = c.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))

        // MCP
        StatusCard(
            title = when (mcpOk) {
                true -> "✓ 一木 MCP 连通"
                false -> "✗ MCP 未连通"
                else -> "… 检测中"
            },
            sub = mcpMsg,
            color = if (mcpOk == true) c.secondaryContainer else c.errorContainer
        ) {
            Row {
                Button(onClick = { probe() }) { Text("重新探测") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { editing = !editing }) {
                    Text(if (editing) "收起" else "改地址")
                }
            }
            if (editing) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("MCP 地址") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = tokenText,
                    onValueChange = { tokenText = it },
                    label = { Text("令牌") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Button(onClick = {
                    McpConfig.save(activity, urlText, tokenText)
                    editing = false
                    probe()
                }) { Text("保存并重连") }
                Spacer(Modifier.height(6.dp))
                Text(
                    "换 WiFi/热点后 IP 会变，在这里改即可，不用重装",
                    fontSize = 10.sp
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 通知权限
        StatusCard(
            title = if (granted) "✓ 通知监听已开启" else "✗ 通知监听未开启",
            sub = BillListenerService.lastStatus,
            color = if (granted) c.secondaryContainer else c.errorContainer
        ) {
            if (!granted) Button(onClick = {
                activity.startActivity(
                    Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text("去开启") }
        }

        Spacer(Modifier.height(10.dp))

        // 无障碍读屏（主路径）
        StatusCard(
            title = if (a11yOn) "✓ 读屏服务已开启（主路径）" else "✗ 读屏服务未开启",
            sub = if (ScreenReaderService.running) {
                if (a11yLast.isNotBlank())
                    "监听中 · 命中 $a11yHits 次\n最后识别: $a11yLast"
                else "监听中 · 命中 $a11yHits 次"
            } else "未运行",
            color = if (a11yOn) c.secondaryContainer else c.errorContainer
        ) {
            if (!a11yOn) Button(onClick = {
                activity.startActivity(
                    Intent("android.settings.ACCESSIBILITY_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }) { Text("去开启") }
        }

        Spacer(Modifier.height(10.dp))

        // 订单扫描（主链路）
        StatusCard(
            title = if (a11yOn) "✓ 无障碍识别已就绪" else "✗ 无障碍未开启",
            sub = "已记账 $written 笔",
            color = if (a11yOn) c.secondaryContainer else c.errorContainer
        ) {
            Text("淘宝收银台自动识别金额与银行卡，付款后写入一木", fontSize = 10.sp)
        }

        Spacer(Modifier.height(10.dp))

        // 音量键双击触发（主入口）
        var volOn by remember { mutableStateOf(activity.getSharedPreferences("ball", 0).getBoolean("volkey", true)) }
        StatusCard(
            title = if (volOn) "✓ 双击音量减键 = 识屏记账" else "音量键触发已关闭",
            sub = "$volStat\n连接: ${VolumeKeyWatcher.diag}\n按两下音量减键即可",
            color = if (volOn) c.primaryContainer else c.surfaceVariant
        ) {
            Button(onClick = {
                if (volOn) VolumeKeyWatcher.stop() else VolumeKeyWatcher.start()
                volOn = !volOn
                activity.getSharedPreferences("ball", 0).edit().putBoolean("volkey", volOn).apply()
            }) { Text(if (volOn) "关闭" else "开启") }
        }

        Spacer(Modifier.height(10.dp))

        // 悬浮球 / AI 识屏
        var ballOn by remember { mutableStateOf(activity.getSharedPreferences("ball", 0).getBoolean("on", true)) }

        StatusCard(
            title = when {
                !canOverlay -> "✗ 缺少悬浮窗权限"
                ballOn -> "✓ 悬浮球已开启（AI 兜底）"
                else -> "悬浮球已关闭"
            },
            sub = "屏幕边缘的小圆点 · 点一下识屏记账\n$scanRes",
            color = when {
                !canOverlay -> c.errorContainer
                ballOn -> c.tertiaryContainer
                else -> c.surfaceVariant
            }
        ) {
            if (!canOverlay) {
                Button(onClick = {
                    val i = android.content.Intent(
                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:${activity.packageName}"))
                    activity.startActivity(i)
                }) { Text("去授权悬浮窗") }
                Spacer(Modifier.height(4.dp))
                Text("系统里不会显示这个开关，是因为没声明权限；装上本版后才会出现", fontSize = 10.sp)
            } else {
                Button(onClick = {
                    val app = activity.application as? App
                    if (ballOn) { App.stopBall() } else { App.startBall() }
                    ballOn = !ballOn
                    activity.getSharedPreferences("ball", 0).edit().putBoolean("on", ballOn).apply()
                }) { Text(if (ballOn) "关闭悬浮球" else "开启悬浮球") }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 最近一次结果
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text("最近一次", fontSize = 12.sp, color = c.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(lastResult, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                if (detail.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(detail, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
                if (pending > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text("暂存待补记: $pending 笔", fontSize = 12.sp)
                    TextButton(onClick = { scope.launch { withContext(Dispatchers.IO) { AutoBook.flushPending() } } }) {
                        Text("立即补记")
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("信号流水 (${signals.size})", fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        if (signals.isEmpty()) {
            Text("等待支付…\n去淘宝下单，停在确认支付页面", fontSize = 12.sp, color = c.onSurfaceVariant)
        } else {
            signals.take(15).forEach {
                Text("· $it", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
fun StatusCard(
    title: String,
    sub: String,
    color: androidx.compose.ui.graphics.Color,
    extra: @Composable () -> Unit
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = color)) {
        Column(Modifier.padding(14.dp)) {
            Text(title, fontSize = 15.sp)
            if (sub.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(sub, fontSize = 11.sp)
            }
            Spacer(Modifier.height(8.dp))
            extra()
        }
    }
}