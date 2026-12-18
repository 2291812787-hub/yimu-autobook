package top.webchangming.yimubook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ProbeScreen()
                }
            }
        }
    }
}

@Composable
fun ProbeScreen() {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ProbeResult?>(null) }

    fun run() {
        if (loading) return
        loading = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                McpClient(token = BuildConfig.MCP_TOKEN).probe()
            }
            result = r
            loading = false
        }
    }

    LaunchedEffect(Unit) { run() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text("一木自动记账 · 连通性验证", fontSize = 20.sp)
        Spacer(Modifier.height(4.dp))
        Text(BuildConfig.MCP_URL, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        Spacer(Modifier.height(16.dp))

        Button(onClick = { run() }, enabled = !loading) {
            Text(if (loading) "正在连接…" else "重新探测")
        }

        Spacer(Modifier.height(16.dp))

        result?.let { r ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(
                        if (r.ok) "✓ 连通" else "✗ 失败",
                        fontSize = 16.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(r.message, fontSize = 14.sp)
                }
            }
            if (r.raw.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text("原始响应", fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    r.raw,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}