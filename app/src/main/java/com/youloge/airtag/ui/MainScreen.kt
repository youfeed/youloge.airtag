package com.youloge.airtag.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    onToggleCapture: () -> Unit,
    onRetryUpload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("离线轨迹采集") }) },
        modifier = modifier.fillMaxSize(),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .padding(16.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("采集服务", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (state.running) "运行中 · 前台常驻" else "已停止",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "最近点位：${state.lastSample}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = state.diagnosticText.ifBlank { "诊断信息加载中" },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onToggleCapture,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.running) "停止采集" else "开始采集")
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("待上报", state.pending.toString(), Modifier.weight(1f))
                StatCard("已上报", state.uploaded.toString(), Modifier.weight(1f))
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("上报状态", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text("网络：${if (state.online) "已连接" else "断开"}")
                    Text(state.uploadText)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onRetryUpload,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = state.online,
                    ) {
                        Text("立即重试上报")
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("上报返回信息", style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = state.responseText.ifBlank { "暂无" },
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "提交 ID：${state.requestId.ifBlank { "—" }}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                    )
                    Text(
                        text = "返回 ID：${state.responseId.ifBlank { "—" }}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                    )
                }
            }

            AnimatedVisibility(visible = !state.configured) {
                Text(
                    "未配置服务器地址：点位仍会在本地缓存，配置后自动上报。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(value, style = MaterialTheme.typography.headlineMedium)
        }
    }
}
