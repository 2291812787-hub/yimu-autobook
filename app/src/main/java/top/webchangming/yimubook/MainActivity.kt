package top.webchangming.yimubook

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) { MainScreen(this@MainActivity) }
            }
        }
    }
}

private fun notificationAccessEnabled(ctx: android.content.Context): Boolean {
    val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
    return flat.split(':').any { it.startsWith(ctx.packageName) }
}

@Composable
fun MainScreen(activity: MainActivity) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ProbeResult?>(null) }
    var captured by remember { mutableStateOf(listOf<JSONObject>()) }
    var granted by remember { mutableStateOf(notificationAccessEnabled(activity)) }
    var status by remember { mutableStateOf(BillListenerService.lastStatus) }
    var showRaw by remember { mutableStateOf(false) }

    fun refresh() {
        captured = BillListenerService.recent.toList()
        status = BillListenerService.lastStatus
        granted = notificationAccessEnabled(activity)
    }

    fun probe() {
        if (loading) return
        loading = true
        scope.launch {
            result = withContext(Dispatchers.IO) {
                McpClient(token = BuildConfig.MCP_TOKEN).probe()
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        probe()
        refresh()
        while (true) {
            kotlinx.coroutines.delay(2000)
            refresh()
        }
    }

    val colors = MaterialTheme.colorScheme

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(18.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("一木自动记账", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("第一步 · 通知识别（暂不写入）", fontSize = 12.sp, color = colors.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))

        // ---- MCP 状态 ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(if (result?.ok == true) "✓ 一木 MCP 连通" else "✗ MCP 未连通", fontSize = 15.sp)
                result?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it.message, fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                Button(onClick = { probe() }, enabled = !loading) {
                    Text(if (loading) "连接中…" else "重新探测")
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---- 通知权限 ----
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    if (granted) "✓ 通知使用权已开启" else "✗ 通知使用权未开启",
                    fontSize = 15.sp
                )
                Spacer(Modifier.height(4.dp))
                Text(status, fontSize = 12.sp, color = colors.onSurfaceVariant)
                if (!granted) {
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = {
                        activity.startActivity(
                            Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }) { Text("去开启") }
                    Text(
                        "在列表中勾选「一木自动记账」",
                        fontSize = 11.sp,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---- 捕获记录 ----
        Text("已捕获 ${captured.size} 条", fontSize = 15.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))

        if (captured.isEmpty()) {
            Text(
                "等待支付通知…\n去用支付宝或微信付一笔试试",
                fontSize = 13.sp,
                color = colors.onSurfaceVariant
            )
        } else {
            captured.take(20).forEach { rec ->
                Card(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (rec.optString("type") == "income")
                            colors.tertiaryContainer else colors.secondaryContainer
                    )
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                (if (rec.optString("type") == "income") "+" else "−") +
                                        " ¥" + rec.optDouble("amount"),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.weight(1f))
                            Text(
                                when (rec.optString("pkg")) {
                                    "com.eg.android.AlipayGphone" -> "支付宝"
                                    "com.tencent.mm" -> "微信"
                                    "com.android.mms" -> "短信"
                                    else -> rec.optString("pkg").substringAfterLast('.')
                                },
                                fontSize = 11.sp
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            rec.optString("category") + "-" + rec.optString("subCategory"),
                            fontSize = 13.sp
                        )
                        Text(
                            rec.optString("merchant"),
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "「" + rec.optString("title") + "」" + rec.optString("text"),
                            fontSize = 10.sp,
                            color = colors.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        TextButton(onClick = { showRaw = !showRaw }) {
            Text(if (showRaw) "隐藏原始响应" else "查看原始响应", fontSize = 12.sp)
        }
        if (showRaw) {
            Text(result?.raw ?: "", fontSize = 10.sp, fontFamily = FontFamily.Monospace)
        }
        Spacer(Modifier.height(30.dp))
    }
}