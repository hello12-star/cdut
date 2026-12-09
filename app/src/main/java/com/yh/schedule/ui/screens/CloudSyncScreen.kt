package com.yh.schedule.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.yh.schedule.BuildConfig
import com.yh.schedule.core.cloud.CloudAction
import com.yh.schedule.core.cloud.CloudProbe
import com.yh.schedule.core.cloud.CloudSyncRepository
import com.yh.schedule.core.cloud.SyncOutcome
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 云同步页：登录/注册、手动同步、冲突三选一。
 * 不展示、不上传任何教务凭据；服务端地址仅 debug 包可改。
 */
@Composable
fun CloudSyncScreen(repo: CloudSyncRepository, onBack: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val studentId by repo.studentId.collectAsState(initial = null)
    val nickname by repo.nickname.collectAsState(initial = "")
    val serverUrl by repo.serverUrl.collectAsState(initial = "")
    val version by repo.version.collectAsState(initial = 0)
    val lastSyncedAt by repo.lastSyncedAt.collectAsState(initial = 0L)

    var serverDraft by remember { mutableStateOf(serverUrl) }
    var sidDraft by remember { mutableStateOf("") }
    var passwordDraft by remember { mutableStateOf("") }
    var nicknameDraft by remember { mutableStateOf("") }
    var inviteDraft by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf<SyncOutcome.Conflict?>(null) }
    // 取消冲突弹窗后保留冲突状态（spec 4.4），页面顶部持续提示直到处理
    var showConflictDialog by remember { mutableStateOf(false) }

    LaunchedEffect(serverUrl) {
        if (serverDraft.isBlank()) serverDraft = serverUrl
    }

    fun run(action: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            message = null
            try {
                action()
            } finally {
                busy = false
            }
        }
    }

    fun report(outcome: SyncOutcome) {
        when (outcome) {
            is SyncOutcome.Synced -> {
                conflict = null
                showConflictDialog = false
                message = "同步完成：v${outcome.version}"
                Toast.makeText(context, "同步完成", Toast.LENGTH_SHORT).show()
            }
            is SyncOutcome.Conflict -> {
                conflict = outcome
                showConflictDialog = true
            }
            SyncOutcome.NeedLogin -> message = "登录已过期，请重新登录云账号"
            is SyncOutcome.Refused -> message = outcome.message
            is SyncOutcome.Error -> message = "同步失败：${outcome.message}"
        }
    }

    fun doLogin() = run {
        val result = repo.login(serverDraft, sidDraft, passwordDraft)
        when (result) {
            is CloudAction.Ok -> {
                passwordDraft = ""
                message = when (val probe = repo.probeAfterLogin()) {
                    CloudProbe.Empty -> "登录成功，云端暂无数据；点「立即同步」可上传本机"
                    is CloudProbe.HasData ->
                        "登录成功，云端已有 v${probe.version}；点「立即同步」可选择恢复或覆盖"
                    CloudProbe.NeedLogin -> "登录成功，但会话校验失败，请重新登录"
                    is CloudProbe.Error -> "登录成功；检查云端状态失败：${probe.message}"
                }
            }
            is CloudAction.Error -> message = result.message
        }
    }

    fun doRegister() = run {
        val result = repo.register(
            serverDraft, sidDraft, passwordDraft, nicknameDraft, inviteDraft,
        )
        when (result) {
            is CloudAction.Ok -> {
                passwordDraft = ""
                inviteDraft = ""
                message = when (val probe = repo.probeAfterLogin()) {
                    CloudProbe.Empty -> "注册成功，云端暂无数据；点「立即同步」可上传本机"
                    is CloudProbe.HasData ->
                        "注册成功，云端已有 v${probe.version}；点「立即同步」可选择恢复或覆盖"
                    CloudProbe.NeedLogin -> "注册成功，但会话校验失败，请重新登录"
                    is CloudProbe.Error -> "注册成功；检查云端状态失败：${probe.message}"
                }
            }
            is CloudAction.Error -> message = result.message
        }
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Text("云同步", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.width(22.dp).height(22.dp))
                }
            }

            // 取消弹窗后冲突仍保留：顶部持续提示，直到恢复/覆盖/重新同步成功
            conflict?.let { c ->
                if (!showConflictDialog) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "有待处理冲突（云端 v${c.serverVersion}）",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { showConflictDialog = true }) {
                                Text("处理冲突")
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (studentId == null) {
                    Text(
                        "登录云账号后，可在多台设备同步课表、自定义日程与考试。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Filled.Cloud, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    nickname.ifBlank { "云账号" },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                            Text("学号：${studentId ?: ""}", style = MaterialTheme.typography.bodyMedium)
                            Text("云端版本：v$version", style = MaterialTheme.typography.bodySmall)
                            Text(
                                "上次同步：" + formatTime(lastSyncedAt),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    Text(
                        "同步内容：课表、自定义日程、考试与偏好；不含教务密码、Cookie、成绩。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                OutlinedTextField(
                    value = serverDraft,
                    onValueChange = { serverDraft = it },
                    label = { Text("服务器地址") },
                    singleLine = true,
                    enabled = BuildConfig.DEBUG,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!BuildConfig.DEBUG) {
                    Text(
                        "正式版服务器地址固定，开发调试请在 debug 包修改。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (studentId == null) {
                    OutlinedTextField(
                        value = sidDraft,
                        onValueChange = { sidDraft = it.filter(Char::isDigit).take(20) },
                        label = { Text("学号（6-20 位数字）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = passwordDraft,
                        onValueChange = { passwordDraft = it },
                        label = { Text("云账号密码（至少 8 位）") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = nicknameDraft,
                        onValueChange = { nicknameDraft = it.take(20) },
                        label = { Text("昵称（注册用，可空）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = inviteDraft,
                        onValueChange = { inviteDraft = it },
                        label = { Text("邀请码（注册用）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { doLogin() }, enabled = !busy) { Text("登录") }
                        OutlinedButton(onClick = { doRegister() }, enabled = !busy) {
                            Text("注册")
                        }
                    }
                } else {
                    Button(
                        onClick = {
                            run {
                                if (BuildConfig.DEBUG) repo.updateServerUrl(serverDraft)
                                report(repo.syncNow())
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("立即同步") }

                    OutlinedButton(
                        onClick = {
                            run {
                                val count = repo.rebuildRemindersIfEnabled()
                                message = if (count == null) {
                                    "未重建提醒：请先在「提醒」里开启并授予日历权限"
                                } else {
                                    "已重建 $count 天提醒"
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("重建日历提醒") }

                    OutlinedButton(
                        onClick = {
                            run {
                                repo.logout()
                                message = "已退出云账号，本地数据保留"
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("退出云账号") }
                }

                message?.let {
                    HorizontalDivider()
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }

                Text(
                    "提示：云同步不替代教务登录；卸载重装后先登录云账号即可恢复课表与提醒。",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Normal,
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showConflictDialog) conflict?.let { c ->
        AlertDialog(
            onDismissRequest = { showConflictDialog = false },
            title = { Text("云端数据更新") },
            text = {
                Text(
                    "云端版本 v${c.serverVersion} 与本机记录不一致。\n" +
                        "从云端恢复会先自动备份本机数据；用本机覆盖会丢弃云端版本。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConflictDialog = false
                        run {
                            message = repo.restoreFromCloud(c.serverVersion, c.payload).fold(
                                onSuccess = { days ->
                                    conflict = null
                                    if (days == null) {
                                        "已恢复，提醒未重建（开关关闭/无权限/无数据）"
                                    } else {
                                        "已恢复并重建 $days 天提醒"
                                    }
                                },
                                onFailure = { "恢复失败：${it.message ?: "请稍后重试"}" },
                            )
                        }
                    },
                ) { Text("从云端恢复") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            showConflictDialog = false
                            run { report(repo.overwriteWithLocal(c.serverVersion)) }
                        },
                    ) { Text("用本机覆盖") }
                    TextButton(onClick = { showConflictDialog = false }) { Text("取消") }
                }
            },
        )
    }
}

private fun formatTime(epochMillis: Long): String {
    if (epochMillis <= 0) return "从未同步"
    return runCatching {
        Instant.ofEpochMilli(epochMillis)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    }.getOrDefault("未知")
}
