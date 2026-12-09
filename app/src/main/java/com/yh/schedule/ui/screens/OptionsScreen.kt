package com.yh.schedule.ui.screens

import android.Manifest
import android.webkit.CookieManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.SwipeRight
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Web
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yh.schedule.core.ReminderCalendar
import com.yh.schedule.core.SchoolCalendar
import com.yh.schedule.core.UpdateManager
import com.yh.schedule.core.WebConst
import com.yh.schedule.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * 选项页：参考源码 HomeSettingScreen 的框架 —— 分组卡片 + 图标列表项。
 *
 * 原来的「服务」页已取消：它的办事入口（砚湖易办、智慧后勤、缴费平台、学生邮箱）
 * 已按源码的做法并入「查询中心」，这里只保留账号、接入方式与关于。
 */
@Composable
fun OptionsScreen(
    repo: Repository,
    demo: Boolean,
    onRelogin: () -> Unit,
    /** 打开「维护与关于」页（开源引用 / 用户协议） */
    onOpenLicenses: () -> Unit = {},
    /** 打开「云同步」页 */
    onOpenCloudSync: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf<String?>(null) }
    var showLogout by remember { mutableStateOf(false) }
    var showThemePicker by remember { mutableStateOf(false) }
    var showClearCache by remember { mutableStateOf(false) }
    var showResetTerm by remember { mutableStateOf(false) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<String?>(null) }
    var termStart by remember { mutableStateOf(repo.currentTermStartMonday()) }
    LaunchedEffect(Unit) { account = repo.currentAccount() }

    val themeMode by repo.themeMode.collectAsState(initial = "system")
    val showWeekend by repo.showWeekendDefault.collectAsState(initial = false)
    val showOverdue by repo.showOverdueDefault.collectAsState(initial = false)
    val webViewDark by repo.webViewDark.collectAsState(initial = false)
    val courseAlpha by repo.courseAlpha.collectAsState(initial = 1f)
    val courseTextScale by repo.courseTextScale.collectAsState(initial = 1f)
    val courseLineScale by repo.courseLineScale.collectAsState(initial = 1f)
    val infiniteWheel by repo.infiniteWheel.collectAsState(initial = true)
    val autoRefresh by repo.autoRefreshLogin.collectAsState(initial = false)
    val colorfulCourses by repo.colorfulCourses.collectAsState(initial = true)
    val reminderEnabled by repo.reminderEnabled.collectAsState(initial = false)
    val reminderHour by repo.reminderHour.collectAsState(initial = 22)
    val reminderMinute by repo.reminderMinute.collectAsState(initial = 0)
    val cloudSid by repo.cloud.studentId.collectAsState(initial = null)
    val cloudVersion by repo.cloud.version.collectAsState(initial = 0)
    var showReminderTime by remember { mutableStateOf(false) }
    var hourDraft by remember { mutableStateOf("22") }
    var minuteDraft by remember { mutableStateOf("00") }
    LaunchedEffect(reminderHour, reminderMinute) {
        hourDraft = reminderHour.toString().padStart(2, '0')
        minuteDraft = reminderMinute.toString().padStart(2, '0')
    }
    val reminderTimeText = "%02d:%02d".format(reminderHour, reminderMinute)
    val autoCalibrateTerm by repo.autoCalibrateTerm.collectAsState(initial = true)
    val updateState by UpdateManager.state.collectAsState()
    // 接入方式是运行期自动判定的：订阅版本号，网络切换后这一行文案跟着更新
    val accessVersion by com.yh.schedule.core.NetworkAccess.version.collectAsState()
    val useVpnNow = remember(accessVersion) { WebConst.USE_VPN }

    var alphaDraft by remember { mutableFloatStateOf(courseAlpha) }
    var textScaleDraft by remember { mutableFloatStateOf(courseTextScale) }
    var lineScaleDraft by remember { mutableFloatStateOf(courseLineScale) }
    LaunchedEffect(courseAlpha) { alphaDraft = courseAlpha }
    LaunchedEffect(courseTextScale) { textScaleDraft = courseTextScale }
    LaunchedEffect(courseLineScale) { lineScaleDraft = courseLineScale }

    val context = LocalContext.current
    val versionName = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    val raw = repo.exportBackupJson()
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(raw.toByteArray(Charsets.UTF_8))
                        } ?: error("无法打开输出文件")
                    }
                }
                Toast.makeText(
                    context,
                    if (result.isSuccess) "备份已导出"
                    else "导出失败：${result.exceptionOrNull()?.message.orEmpty()}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use {
                            it.readText()
                        }
                    }
                }.getOrNull()
                if (raw.isNullOrBlank()) {
                    Toast.makeText(context, "读取备份失败", Toast.LENGTH_LONG).show()
                } else {
                    pendingRestore = raw
                    showRestoreConfirm = true
                }
            }
        }
    }

    var calendarAction by remember { mutableStateOf<String?>(null) }

    fun clearReminders() {
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { ReminderCalendar.clear(context) }
            }
            Toast.makeText(
                context,
                if (result.isSuccess) "已清除本应用写入的提醒"
                else "清除失败：${result.exceptionOrNull()?.message.orEmpty()}",
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    fun syncReminders() {
        scope.launch {
            val result = runCatching {
                val courses = repo.timetable(SchoolCalendar.currentWeek())
                val exams = repo.exams()
                if (courses.isEmpty() && exams.isEmpty()) return@runCatching -1
                withContext(Dispatchers.IO) {
                    ReminderCalendar.sync(
                        context, courses, exams, termStart, reminderHour, reminderMinute,
                    )
                }
            }
            result.onSuccess { count ->
                Toast.makeText(
                    context,
                    if (count < 0) "没有可同步的课程或考试，请先刷新课表/考试"
                    else "已写入 $count 天提醒；系统日历会在前一天 $reminderTimeText 通知",
                    Toast.LENGTH_LONG,
                ).show()
            }.onFailure {
                Toast.makeText(context, "同步失败：${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val calendarPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        val granted = result[Manifest.permission.READ_CALENDAR] == true &&
                result[Manifest.permission.WRITE_CALENDAR] == true
        if (granted) {
            when (calendarAction) {
                "sync" -> syncReminders()
                "clear" -> clearReminders()
            }
        } else {
            Toast.makeText(context, "需要日历权限才能写入/清除提醒", Toast.LENGTH_LONG).show()
        }
        calendarAction = null
    }

    fun askCalendar(action: String) {
        if (ReminderCalendar.hasPermission(context)) {
            if (action == "sync") syncReminders() else clearReminders()
        } else {
            calendarAction = action
            calendarPermissionLauncher.launch(
                arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            )
        }
    }

    /** 导出当前周课表长图：写应用下载目录后弹分享面板 */
    fun exportPng() {
        scope.launch {
            val result = runCatching {
                val week = com.yh.schedule.core.SchoolCalendar.currentWeek()
                val courses = repo.timetable(week)
                val bmp = com.yh.schedule.core.TimetableExporter.toBitmap(courses, week, "第${week}周")
                val file = withContext(Dispatchers.IO) {
                    com.yh.schedule.core.TimetableExporter.writeToDownloads(
                        context, "掌上成理课表-第${week}周.png",
                    ) { out -> bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out) }
                }
                bmp.recycle()
                com.yh.schedule.core.TimetableExporter.share(context, file, "image/png")
            }
            if (result.isFailure) {
                Toast.makeText(
                    context,
                    "导出失败：${result.exceptionOrNull()?.message.orEmpty()}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** 导出整学期 .ics：每次上课一条事件，导入系统日历后自动提醒 */
    fun exportIcs() {
        scope.launch {
            val result = runCatching {
                val courses = repo.timetable(com.yh.schedule.core.SchoolCalendar.currentWeek())
                val text = com.yh.schedule.core.TimetableExporter.toIcs(courses)
                val file = withContext(Dispatchers.IO) {
                    com.yh.schedule.core.TimetableExporter.writeToDownloads(
                        context, "掌上成理课表.ics",
                    ) { out -> out.write(text.toByteArray(Charsets.UTF_8)) }
                }
                com.yh.schedule.core.TimetableExporter.share(context, file, "text/calendar")
            }
            if (result.isFailure) {
                Toast.makeText(
                    context,
                    "导出失败：${result.exceptionOrNull()?.message.orEmpty()}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column {
                Text(
                    "选项",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "账号、接入方式与应用信息。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }

        item {
            OptionSection("应用更新") {
                OptionRow(
                    icon = Icons.Filled.SystemUpdate,
                    title = "检查更新",
                    subtitle = updateSubtitle(updateState, versionName),
                    onClick = { scope.launch { UpdateManager.check(context) } },
                )
                when (val s = updateState) {
                    is UpdateManager.UpdateState.Available -> {
                        OptionDivider()
                        UpdateAvailableBlock(
                            info = s.info,
                            patchApplicable = UpdateManager.canUsePatch(context, s.info),
                            onDownloadFull = {
                                UpdateManager.download(context, s.info, tryPatch = false)
                            },
                            onDownloadPatch = {
                                UpdateManager.download(context, s.info, tryPatch = true)
                            },
                            onDismiss = { UpdateManager.dismiss() },
                        )
                    }

                    is UpdateManager.UpdateState.Downloading -> {
                        OptionDivider()
                        UpdateDownloadingBlock(s)
                    }

                    is UpdateManager.UpdateState.Merging -> {
                        OptionDivider()
                        UpdateMergingBlock()
                    }

                    is UpdateManager.UpdateState.Downloaded -> {
                        OptionDivider()
                        UpdateDownloadedBlock(
                            info = s.info,
                            onInstall = { UpdateManager.install(context, s.info) },
                            onDelete = { UpdateManager.deleteDownloaded(context) },
                        )
                    }

                    is UpdateManager.UpdateState.Failed -> {
                        OptionDivider()
                        UpdateFailedBlock(
                            state = s,
                            onRetry = {
                                val info = s.info
                                if (info != null) {
                                    UpdateManager.download(context, info)
                                } else {
                                    scope.launch { UpdateManager.check(context) }
                                }
                            },
                        )
                    }

                    else -> {}
                }
            }
        }

        item {
            OptionSection("提醒") {
                OptionRow(
                    icon = Icons.Filled.Notifications,
                    title = "自动提醒",
                    subtitle = if (reminderEnabled) {
                        "已开启：前一天 $reminderTimeText 由系统日历通知"
                    } else {
                        "已关闭；开启后同步课表/考试时自动写入日历"
                    },
                    onClick = {
                        scope.launch { repo.setReminderEnabled(!reminderEnabled) }
                    },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.DateRange,
                    title = "提醒时间",
                    subtitle = "$reminderTimeText（点按修改，提前一天提醒）",
                    onClick = { showReminderTime = true },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Notifications,
                    title = "同步上课/考试提醒",
                    subtitle = "前一天 $reminderTimeText 由系统日历通知；需日历权限",
                    onClick = { askCalendar("sync") },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Delete,
                    title = "清除已同步提醒",
                    subtitle = "只删除本应用写入的日历提醒",
                    onClick = { askCalendar("clear") },
                )
            }
        }

        item {
            OptionSection("账号与登录") {
                OptionRow(
                    icon = Icons.Filled.Person,
                    title = "当前账号",
                    subtitle = when {
                        account.isNullOrBlank() -> "未登录"
                        demo -> "演示模式 · $account"
                        else -> account!!
                    },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Refresh,
                    title = "刷新登录状态 / 切换账号",
                    subtitle = "重新走统一认证，可改用另一个账号",
                    onClick = {
                        // 不再进来就清 Cookie：清完如果用户中途取消登录，会话已死但
                        // 登录态还在，之后所有抓取都报「登录已过期」——这正是
                        // 「刷新登录容易无效」的成因。改由登录页在检测到输入了
                        // 不同账号时再清（同账号刷新保留会话，TGC 还有效时秒过）。
                        // 顺手检查一次更新；结果会显示在选项页顶部，不打断登录
                        scope.launch { UpdateManager.check(context) }
                        onRelogin()
                    },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Logout,
                    title = "退出登录",
                    subtitle = "清除会话、课表缓存与网页 Cookie",
                    danger = true,
                    onClick = { showLogout = true },
                )
            }
        }

        item {
            OptionSection("外观") {
                OptionRow(
                    icon = Icons.Filled.DarkMode,
                    title = "深色模式",
                    subtitle = themeLabel(themeMode),
                    onClick = { showThemePicker = true },
                )
                OptionDivider()
                OptionSwitchRow(
                    icon = Icons.Filled.Web,
                    title = "网页强制深色",
                    subtitle = "仅在深色主题下生效；部分教务网页可能不支持",
                    checked = webViewDark,
                ) { on -> scope.launch { repo.setWebViewDark(on) } }
            }
        }

        item {
            OptionSection("显示") {
                OptionSwitchRow(
                    icon = Icons.Filled.DateRange,
                    title = "默认展开周末",
                    subtitle = "课表固定按 7 天显示；关闭时仅本周有周末课才展开",
                    checked = showWeekend,
                ) { on -> scope.launch { repo.setShowWeekendDefault(on) } }
                OptionDivider()
                OptionSwitchRow(
                    icon = Icons.Filled.History,
                    title = "聚焦页展开已过期",
                    subtitle = "进入聚焦页时默认展开已过期日程",
                    checked = showOverdue,
                ) { on -> scope.launch { repo.setShowOverdueDefault(on) } }
                OptionDivider()
                OptionSwitchRow(
                    icon = Icons.Filled.Tune,
                    title = "无限滚轮",
                    subtitle = "时间选择器滑到头后继续循环，不会停住",
                    checked = infiniteWheel,
                ) { on -> scope.launch { repo.setInfiniteWheel(on) } }
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.SwipeRight,
                    title = "预测性返回",
                    subtitle = "已启用系统预测性返回（Android 13+ 返回手势）",
                )
            }
        }

        item {
            OptionSection("课表外观") {
                OptionSliderRow(
                    icon = Icons.Filled.Tune,
                    title = "课程块透明度",
                    valueText = "${(alphaDraft * 100).roundToInt()}%",
                    value = alphaDraft,
                    valueRange = 0.3f..1f,
                    onValueChange = { alphaDraft = it },
                    onValueChangeFinished = {
                        scope.launch { repo.setCourseAlpha(alphaDraft) }
                    },
                )
                OptionDivider()
                OptionSliderRow(
                    icon = Icons.Filled.MenuBook,
                    title = "课程文字大小",
                    valueText = "${(textScaleDraft * 100).roundToInt()}%",
                    value = textScaleDraft,
                    valueRange = 0.75f..1.35f,
                    onValueChange = { textScaleDraft = it },
                    onValueChangeFinished = {
                        scope.launch { repo.setCourseTextScale(textScaleDraft) }
                    },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Tune,
                    title = "课程配色",
                    subtitle = if (colorfulCourses) "多彩：每门课不同颜色（点课程搜索里的色点可单独改）"
                    else "统一：所有课程同一个颜色",
                    onClick = { scope.launch { repo.setColorfulCourses(!colorfulCourses) } },
                )
                OptionDivider()
                OptionSliderRow(
                    icon = Icons.Filled.MenuBook,
                    title = "课程文字行距",
                    valueText = "${(lineScaleDraft * 100).roundToInt()}%",
                    value = lineScaleDraft,
                    valueRange = 0.85f..1.6f,
                    onValueChange = { lineScaleDraft = it },
                    onValueChangeFinished = {
                        scope.launch { repo.setCourseLineScale(lineScaleDraft) }
                    },
                )
            }
        }

        item {
            OptionSection("课表导出") {
                OptionRow(
                    icon = Icons.Filled.Image,
                    title = "导出课表长图",
                    subtitle = "当前周课表存成 PNG，可直接发群里",
                    onClick = { exportPng() },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.CalendarMonth,
                    title = "导出 .ics 日历",
                    subtitle = "整学期课程导入系统日历，含教室与教师",
                    onClick = { exportIcs() },
                )
            }
        }

        item {
            OptionSection("网络接入") {
                OptionRow(
                    icon = Icons.Filled.Language,
                    title = "接入方式",
                    subtitle = if (useVpnNow) {
                        "当前：校外 WebVPN（校园网 WiFi 时自动改为直连）"
                    } else {
                        "当前：校园网直连（离开校园网后自动改用 WebVPN）"
                    },
                )
                OptionDivider()
                OptionSwitchRow(
                    icon = Icons.Filled.Refresh,
                    title = "自动刷新登录",
                    subtitle = "冷启动后先进入主页，再用已保存账号密码在后台登录一次 CAS；失败会在聚焦页提示",
                    checked = autoRefresh,
                ) { on ->
                    scope.launch { repo.setAutoRefreshLogin(on) }
                    if (!on) repo.setAutoRefreshFailed(false)
                }
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.CalendarMonth,
                    title = "学期起始日",
                    subtitle = "当前 ${termStart.monthValue}月${termStart.dayOfMonth}日；点按恢复默认 " +                            "${SchoolCalendar.DEFAULT_TERM_START_MONDAY.monthValue}月" +
                            "${SchoolCalendar.DEFAULT_TERM_START_MONDAY.dayOfMonth}日",
                    onClick = { showResetTerm = true },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.DateRange,
                    title = "学期起始日自动校准",
                    subtitle = if (autoCalibrateTerm) {
                        "开启：教务页周次连续两次一致才更新，避免探测错误算错整学期"
                    } else {
                        "已关闭：周次只记录不落库，始终使用当前值"
                    },
                    onClick = {
                        scope.launch { repo.setAutoCalibrateTerm(!autoCalibrateTerm) }
                    },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Delete,
                    title = "清除课表缓存",
                    subtitle = "删除本地课表缓存并重新抓取，不会退出登录",
                    onClick = { showClearCache = true },
                )
            }
        }

        item {
            OptionSection("云同步") {
                OptionRow(
                    icon = Icons.Filled.Cloud,
                    title = if (cloudSid == null) "登录云账号" else "云同步",
                    subtitle = if (cloudSid == null) {
                        "多设备同步课表、自定义日程、考试与提醒"
                    } else {
                        "学号 $cloudSid · 云端版本 v$cloudVersion"
                    },
                    onClick = onOpenCloudSync,
                )
            }
        }

        item {
            OptionSection("备份与恢复") {
                OptionRow(
                    icon = Icons.Filled.Backup,
                    title = "导出备份",
                    subtitle = "自定义日程与偏好保存为 JSON 文件",
                    onClick = {
                        exportLauncher.launch("掌上成理-backup-${LocalDate.now()}.json")
                    },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Restore,
                    title = "从备份恢复",
                    subtitle = "选择 JSON 文件，覆盖当前日程与偏好",
                    onClick = {
                        importLauncher.launch(arrayOf("application/json", "text/plain"))
                    },
                )
            }
        }

        item {
            OptionSection("维护与关于") {
                OptionRow(
                    icon = Icons.Filled.Email,
                    title = "反馈",
                    subtitle = "2145324169@qq.com",
                    onClick = { openExternal(context, "mailto:2145324169@qq.com") },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Code,
                    title = "GitHub 仓库",
                    subtitle = "github.com/hello12-star/cdut",
                    onClick = { openExternal(context, "https://github.com/hello12-star/cdut") },
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.MenuBook,
                    title = "开源引用",
                    subtitle = "本项目使用的开源库与用户协议",
                    onClick = onOpenLicenses,
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Person,
                    title = "开发人员",
                    subtitle = "hello12-star",
                )
                OptionDivider()
                OptionRow(
                    icon = Icons.Filled.Info,
                    title = "版本",
                    subtitle = versionName.ifBlank { "未知" },
                )
            }
        }
    }

    if (showReminderTime) {
        AlertDialog(
            onDismissRequest = { showReminderTime = false },
            title = { Text("提醒时间") },
            text = {
                Column {
                    Text("提前一天提醒，时间范围 00:00-23:59")
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = hourDraft,
                            onValueChange = { hourDraft = it.filter(Char::isDigit).take(2) },
                            label = { Text("时") },
                            singleLine = true,
                            modifier = Modifier.width(100.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        OutlinedTextField(
                            value = minuteDraft,
                            onValueChange = { minuteDraft = it.filter(Char::isDigit).take(2) },
                            label = { Text("分") },
                            singleLine = true,
                            modifier = Modifier.width(100.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val h = hourDraft.toIntOrNull()?.coerceIn(0, 23) ?: 22
                        val m = minuteDraft.toIntOrNull()?.coerceIn(0, 59) ?: 0
                        scope.launch {
                            repo.setReminderTime(h, m)
                            repo.setReminderEnabled(true)
                            repo.cloud.rebuildRemindersIfEnabled()
                        }
                        showReminderTime = false
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showReminderTime = false }) { Text("取消") }
            },
        )
    }

    if (showThemePicker) {
        AlertDialog(
            onDismissRequest = { showThemePicker = false },
            title = { Text("深色模式") },
            text = {
                Column {
                    listOf(
                        "system" to "跟随系统",
                        "light" to "始终浅色",
                        "dark" to "始终深色",
                    ).forEach { (value, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch { repo.setThemeMode(value) }
                                    showThemePicker = false
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = themeMode == value,
                                onClick = {
                                    scope.launch { repo.setThemeMode(value) }
                                    showThemePicker = false
                                },
                            )
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showThemePicker = false }) { Text("取消") }
            },
        )
    }

    if (showLogout) {
        AlertDialog(
            onDismissRequest = { showLogout = false },
            title = { Text("退出登录") },
            text = { Text("将清除登录态、课表缓存与网页 Cookie；自定义日程不会随登出删除。") },
            confirmButton = {
                TextButton(onClick = {
                    showLogout = false
                    scope.launch {
                        CookieManager.getInstance().removeAllCookies(null)
                        CookieManager.getInstance().flush()
                        repo.logout()
                        repo.setAutoRefreshFailed(false)
                    }
                }) { Text("退出", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showLogout = false }) { Text("取消") }
            },
        )
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = {
                showRestoreConfirm = false
                pendingRestore = null
            },
            title = { Text("从备份恢复") },
            text = {
                Text("将用备份覆盖当前自定义日程与偏好；登录状态、课表缓存与账号密码不受影响。")
            },
            confirmButton = {
                TextButton(onClick = {
                    val raw = pendingRestore
                    showRestoreConfirm = false
                    pendingRestore = null
                    if (raw != null) {
                        scope.launch {
                            val result = repo.importBackupJson(raw)
                            if (result.isSuccess) {
                                termStart = repo.currentTermStartMonday()
                                Toast.makeText(context, "备份已恢复", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    "恢复失败：${result.exceptionOrNull()?.message.orEmpty()}",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }
                    }
                }) { Text("恢复", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showRestoreConfirm = false
                    pendingRestore = null
                }) { Text("取消") }
            },
        )
    }

    if (showClearCache) {
        AlertDialog(
            onDismissRequest = { showClearCache = false },
            title = { Text("清除课表缓存") },
            text = { Text("将删除本地课表缓存，下次进入聚焦页会重新抓取；不会退出登录。") },
            confirmButton = {
                TextButton(onClick = {
                    showClearCache = false
                    scope.launch {
                        repo.clearTimetableCache()
                        Toast.makeText(context, "课表缓存已清除", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("清除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showClearCache = false }) { Text("取消") }
            },
        )
    }

    if (showResetTerm) {
        AlertDialog(
            onDismissRequest = { showResetTerm = false },
            title = { Text("恢复默认学期起始日") },
            text = {
                Text(
                    "将恢复为 ${SchoolCalendar.DEFAULT_TERM_START_MONDAY}，课表周次会按默认日期重算。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showResetTerm = false
                    scope.launch {
                        repo.resetTermStartMonday()
                        termStart = repo.currentTermStartMonday()
                        Toast.makeText(context, "已恢复默认学期起始日", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("恢复") }
            },
            dismissButton = {
                TextButton(onClick = { showResetTerm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun OptionSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        Card(
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun OptionDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 52.dp),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/** 深色模式枚举值 → 展示文案 */
private fun themeLabel(mode: String): String = when (mode) {
    "light" -> "始终浅色"
    "dark" -> "始终深色"
    else -> "跟随系统"
}

/** 「检查更新」这一行的副标题：把当前状态压成一句人话 */
private fun updateSubtitle(state: UpdateManager.UpdateState, versionName: String): String =
    when (state) {
        UpdateManager.UpdateState.Checking -> "正在检查更新…"
        UpdateManager.UpdateState.UpToDate -> "已是最新版本 ${versionName.ifBlank { "未知" }}"
        is UpdateManager.UpdateState.Available -> "发现新版本 ${state.info.versionName}"
        is UpdateManager.UpdateState.Downloading ->
            if (state.incremental) {
                "正在下载增量包 ${state.progress}%"
            } else {
                "正在下载完整安装包 ${state.progress}%"
            }
        is UpdateManager.UpdateState.Merging -> "正在合成增量包…"
        is UpdateManager.UpdateState.Downloaded -> "新版本 ${state.info.versionName} 已下载，可安装"
        is UpdateManager.UpdateState.Failed -> state.message
        UpdateManager.UpdateState.Idle -> "当前版本 ${versionName.ifBlank { "未知" }}；点按检查"
    }

@Composable
private fun UpdateAvailableBlock(
    info: UpdateManager.UpdateInfo,
    patchApplicable: Boolean,
    onDownloadFull: () -> Unit,
    onDownloadPatch: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        if (info.changelog.isNotBlank()) {
            Text(
                info.changelog,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        // ---- 完整安装：独立入口，永远下载完整 APK ----
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("完整安装", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "完整安装包 ${UpdateManager.formatSize(info.size)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onDownloadFull) { Text("下载并安装") }
        }
        // ---- 增量安装：独立入口，只下载补丁并本机合成；基线不符时明确标不适用 ----
        if (info.patchUrl.isNotBlank() && info.patchSize > 0) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("增量安装", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (patchApplicable) {
                            "增量包 ${UpdateManager.formatSize(info.patchSize)}，只下差异本机合成"
                        } else {
                            "补丁基线与当前安装版本不一致，暂不适用"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (patchApplicable) {
                    TextButton(onClick = onDownloadPatch) { Text("增量安装") }
                } else {
                    Text(
                        "不适用",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDismiss) { Text("稍后") }
        }
    }
}

@Composable
private fun UpdateDownloadingBlock(state: UpdateManager.UpdateState.Downloading) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            if (state.incremental) {
                "正在下载增量包 ${state.progress}%"
            } else {
                "正在下载完整安装包 ${state.progress}%"
            },
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { state.progress / 100f },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun UpdateMergingBlock() {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("正在合成增量包…", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun UpdateDownloadedBlock(
    info: UpdateManager.UpdateInfo,
    onInstall: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            "新版本 ${info.versionName} 已下载",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onDelete) { Text("删除") }
            TextButton(onClick = onInstall) { Text("安装") }
        }
    }
}

@Composable
private fun UpdateFailedBlock(
    state: UpdateManager.UpdateState.Failed,
    onRetry: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            state.message,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        TextButton(onClick = onRetry) { Text("重试") }
    }
}

@Composable
private fun OptionSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun OptionSliderRow(
    icon: ImageVector,
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    valueText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            onValueChangeFinished = onValueChangeFinished,
        )
    }
}

@Composable
private fun OptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)? = null,
    danger: Boolean = false,
) {
    val accent = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val titleColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = titleColor,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onClick != null) {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
