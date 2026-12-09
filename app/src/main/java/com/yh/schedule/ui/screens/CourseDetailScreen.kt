package com.yh.schedule.ui.screens

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.yh.schedule.core.Course
import com.yh.schedule.core.CourseMeta
import com.yh.schedule.core.QzGradeParser
import com.yh.schedule.core.SchoolCalendar
import com.yh.schedule.core.WebConst
import com.yh.schedule.data.Repository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.temporal.ChronoUnit

/**
 * 课程详情页（全屏）。
 *
 * 布局与字段对齐参考源码 `ui/screen/home/search/.../totalCourse/TotalCourseUI.kt` 的 `DetailItems`：
 * 蓝色大标题 + 两列信息块（类型/周数、同班同学/学分）+ 虚线分组 + 单列信息（教师、开设学院/考察方式、
 * 课程代码、学期、班级、上课安排）。
 *
 * 数据来源说明：强智教务课表只给出 课程名/教师/地点/周次/节次；
 * 因此「类型、同班同学、开设学院、考察方式、课程代码、班级」这些合工大专用字段
 * **拿不到就不渲染**（源码同样用 `?.let` 判空），不做任何编造。
 *
 * 学分来自成绩查询页（表头含「课程名称/学分」列）：由 [GradeScraper] 隐藏 WebView
 * 抓取、[com.yh.schedule.core.QzGradeParser] 按表头解析后落 DataStore；抓不到
 * （未出分/登录过期）就不显示学分，不编造。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseDetailScreen(
    courses: List<Course>,
    onDismiss: () -> Unit,
    repo: Repository? = null,
) {
    if (courses.isEmpty()) return
    // 与 AddEventScreen 同样用全屏 Dialog 承载，避免被父级 Box 的约束切掉
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        androidx.compose.material3.Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            CourseDetailContent(courses = courses, onDismiss = onDismiss, repo = repo)
        }
    }
}

/**
 * 进程内记录上次自动抓取学分的时间（ms）。
 * 不做「只抓一次」的永久闩锁：失败（登录过期/网络抖动）后用户下次打开详情页
 * 仍能重试，只是用 60 秒节流避免反复拉起 WebView 打爆教务。
 */
private var lastCreditFetchAt = 0L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CourseDetailContent(
    courses: List<Course>,
    onDismiss: () -> Unit,
    repo: Repository?,
) {
    val main = courses.first()
    val teachers = courses.mapNotNull { it.teacher.takeIf { t -> t.isNotBlank() } }.distinct()
    val weeksText = weeksRangeText(courses.flatMap { it.weeks })
    val scope = rememberCoroutineScope()

    /** null=教务映射里没有这门课（不渲染学分块）；非 null=有数据，学分可为 0（如形势与政策） */
    var meta by remember { mutableStateOf<CourseMeta?>(null) }
    var fetchTick by remember { mutableIntStateOf(0) }

    // 读缓存的课程附加信息；课程不在映射里且距上次尝试超过 60 秒 → 触发一次隐藏抓取
    LaunchedEffect(main.name) {
        if (repo == null) return@LaunchedEffect
        val map = repo.courseMeta()
        meta = QzGradeParser.findMeta(map, main.name)
        val now = System.currentTimeMillis()
        if (meta == null && now - lastCreditFetchAt > 60_000 && repo.loggedIn.first()) {
            lastCreditFetchAt = now
            fetchTick++
        }
    }

    if (fetchTick > 0) {
        GradeScraper(
            tick = fetchTick,
            onMap = { fetched ->
                fetchTick = 0
                if (fetched.isNotEmpty()) {
                    // 抓到整表就落盘：本课程没数据时，其他课程的数据也留给详情页用
                    scope.launch { repo?.cacheCourseMeta(fetched) }
                    QzGradeParser.findMeta(fetched, main.name)?.let { meta = it }
                }
            },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                main.name,
                fontSize = 32.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                lineHeight = 38.sp,
            )
            Spacer(Modifier.height(24.dp))

            // 周数 + 学分（教务选课结果能提供学分；拿不到就只显示周数）
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (weeksText.isNotBlank()) {
                    DetailItem(Icons.Filled.CalendarMonth, "周数", weeksText, Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                val m = meta
                if (m != null) {
                    DetailItem(
                        Icons.Filled.StarBorder,
                        "学分",
                        QzGradeParser.creditText(m.credit),
                        Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(18.dp))

            // 性质 + 编号（选课结果附加字段，抓不到就不渲染）
            val m = meta
            if (m != null && (m.nature.isNotBlank() || m.code.isNotBlank())) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (m.nature.isNotBlank()) {
                        DetailItem(Icons.Filled.Book, "性质", m.nature, Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (m.code.isNotBlank()) {
                        DetailItem(Icons.Filled.Tag, "编号", m.code, Modifier.weight(1f))
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(18.dp))
            }

            DashedDivider(Modifier.fillMaxWidth())
            Spacer(Modifier.height(18.dp))

            // 教师
            if (teachers.isNotEmpty()) {
                DetailItem(Icons.Filled.PersonOutline, "教师", teachers.joinToString("、"))
                Spacer(Modifier.height(18.dp))
                DashedDivider(Modifier.fillMaxWidth())
                Spacer(Modifier.height(18.dp))
            }

            // 学期（按开学周一推算）
            DetailItem(Icons.Filled.BookmarkBorder, "学期", termText())
            Spacer(Modifier.height(18.dp))

            // 上课安排
            val schedule = scheduleTexts(courses)
            if (schedule.isNotEmpty()) {
                DetailItem(
                    Icons.Filled.Schedule,
                    "上课安排",
                    schedule.joinToString("\n"),
                )
                Spacer(Modifier.height(18.dp))
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

/**
 * 隐藏 WebView：打开教务「选课结果」页，把课程表抽成二维文本。
 *
 * 学分是课程既定属性，选课结果页覆盖本学期全部课程且自带学分/课程性质列，
 * 不依赖成绩公布。两段式入口：先开教务首页 `/jsxsd/`（触发教务 SSO，用 CAS TGC
 * 换取教务会话），到达后再开选课结果页——直开深链会拿到 `{"flag1":2}` 未登录响应。
 * 教务会话失效被弹到 CAS 登录页时重试几次仍到不了就放弃，不编造数据。
 * 只认同时含「课程名称」「学分」的表格；frameset 结构与登录检测和 [ExamScraper] 同一套逻辑。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun GradeScraper(
    tick: Int,
    onMap: (Map<String, CourseMeta>) -> Unit,
) {
    androidx.compose.runtime.key(tick) {
        AndroidView(
            modifier = Modifier.size(1.dp),
            factory = { ctx ->
                val view = android.webkit.WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                    android.webkit.CookieManager.getInstance()
                        .setAcceptThirdPartyCookies(this, true)

                    var finished = false
                    var attempts = 0
                    /** false=教务首页阶段（SSO 换票建立会话）；true=已跳转到选课结果页 */
                    var jumped = false

                    // 兜底轮询：教务框架页是深层 frameset，onPageFinished 可能迟迟不触发；
                    // 直接轮询 WebView.url，一旦到达教务域就开选课结果页
                    fun checkAndJump() {
                        if (finished || jumped) return
                        val u = url.orEmpty()
                        if (u.contains("jsxsd")) {
                            android.util.Log.i("GradeScrape", "home ready, open xk result")
                            jumped = true
                            loadUrl(WebConst.JW_XK_RESULT_URL)
                        } else {
                            postDelayed({ checkAndJump() }, 2000)
                        }
                    }
                    postDelayed({ checkAndJump() }, 1500)

                    fun grab() {
                        if (finished) return
                        evaluateJavascript(GRADE_JS) { raw ->
                            if (finished) return@evaluateJavascript
                            val payload = decodeJsString(raw)
                            val json = runCatching { org.json.JSONObject(payload) }.getOrNull()
                            if (json == null) {
                                finished = true
                                android.util.Log.i(
                                    "GradeScrape",
                                    "bad payload: " + raw.take(160),
                                )
                                onMap(emptyMap())
                                return@evaluateJavascript
                            }
                            if (json.optBoolean("ok")) {
                                val arr = json.optJSONArray("rows")
                                val rows = mutableListOf<List<String>>()
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        val r = arr.optJSONArray(i) ?: continue
                                        rows += (0 until r.length()).map { r.optString(it) }
                                    }
                                }
                                finished = true
                                android.util.Log.i(
                                    "GradeScrape",
                                    "ok rows=" + rows.size +
                                            " head=" + rows.firstOrNull()?.joinToString(","),
                                )
                                for (r in rows.drop(1)) {
                                    android.util.Log.i("GradeScrape", "row: " + r.joinToString(","))
                                }
                                onMap(QzGradeParser.parse(rows))
                            } else if (attempts++ < 12) {
                                // 页面还在跑查询/渲染，1.5 秒后再看；登录页直接放弃
                                android.util.Log.i(
                                    "GradeScrape",
                                    "attempt=$attempts notLogin=" + json.optBoolean("notLogin") +
                                            " body=" + json.optString("body"),
                                )
                                if (json.optBoolean("notLogin")) {
                                    finished = true
                                    onMap(emptyMap())
                                    return@evaluateJavascript
                                }
                                postDelayed({ grab() }, 1500)
                            } else {
                                finished = true
                                onMap(emptyMap())
                            }
                        }
                    }

                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun onPageFinished(v: android.webkit.WebView?, url: String?) {
                            if (finished) return
                            val u = url.orEmpty()
                            if (!u.contains("jsxsd")) {
                                // 被弹到 CAS 登录页 / 门户：CAS TGC 失效（短命），本次拿不到票
                                android.util.Log.i("GradeScrape", "bounce: " + u.take(80))
                                if (attempts++ >= 3) {
                                    finished = true
                                    onMap(emptyMap())
                                }
                                return
                            }
                            if (!jumped) {
                                // 到达教务首页：先让它完成 SSO 兑换（建立教务 JSESSIONID），
                                // 直接开深链页面会拿到 {"flag1":2} 未登录响应（实测 2026-12-08）
                                android.util.Log.i("GradeScrape", "home ready, open xk result")
                                jumped = true
                                postDelayed({ loadUrl(WebConst.JW_XK_RESULT_URL) }, 1200)
                            } else if (u.contains("xkgl")) {
                                // 选课结果页：首屏可能只有筛选表单，先点一次「查询」再抓结果表
                                postDelayed({
                                    evaluateJavascript(EXAM_AUTO_QUERY_JS) {
                                        postDelayed({ grab() }, 1800)
                                    }
                                }, 800)
                            }
                        }
                    }
                    loadUrl(WebConst.JW_HOME_URL)
                }
                view
            },
            onRelease = { v ->
                runCatching {
                    v.stopLoading()
                    v.destroy()
                }
            },
        )
    }
}

/** 找同时含「课程名称」「学分」表头的表，抽成二维文本（最多 12 列、100 行） */
private const val GRADE_JS = """
(function(){
  function clean(s){ return (s||'').replace(/\u00a0/g,' ').replace(/\s+/g,' ').trim(); }
  // 强智的成绩结果在 frameset/iframe 里，最多往下找两层，逐个文档扫描
  function docs(){
    var out = [document];
    var fs = document.querySelectorAll('iframe, frame');
    for (var i = 0; i < fs.length; i++) {
      try {
        var d = fs[i].contentDocument; if (!d) continue;
        out.push(d);
        var inner = d.querySelectorAll('iframe, frame');
        for (var j = 0; j < inner.length; j++) {
          try { var dd = inner[j].contentDocument; if (dd) out.push(dd); } catch(e) {}
        }
      } catch(e) {}
    }
    return out;
  }
  var all = docs(), loginText = '';
  for (var k = 0; k < all.length; k++) {
    try { loginText += all[k].body ? (all[k].body.innerText || '') : ''; } catch(e) {}
    var tables = all[k].querySelectorAll('table');
    for (var i = 0; i < tables.length; i++) {
      var probe = clean(tables[i].innerText);
      if (probe.indexOf('课程名称') < 0 || probe.indexOf('学分') < 0) continue;
      var trs = tables[i].querySelectorAll('tr');
      var rows = [];
      for (var r = 0; r < trs.length && r < 100; r++) {
        var cells = trs[r].querySelectorAll('td, th');
        var row = [];
        for (var c = 0; c < cells.length && c < 12; c++) row.push(clean(cells[c].innerText));
        if (row.join('').length === 0) continue;
        rows.push(row);
      }
      if (rows.length >= 2) return JSON.stringify({ok:true, rows:rows});
    }
  }
  var hints = ['账号密码登录','手机动态码登录','统一身份认证','忘记密码','激活账号','msgContent','flag1'];
  for (var h = 0; h < hints.length; h++) {
    if (loginText.indexOf(hints[h]) >= 0) {
      return JSON.stringify({ok:false, notLogin:true, rows:[]});
    }
  }
  return JSON.stringify({ok:false, rows:[], body:clean(loginText.slice(0,120))});
})()
"""

/** 单条信息：左侧图标 + 上方小字标签 + 下方内容 */
@Composable
private fun DetailItem(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, verticalAlignment = Alignment.Top) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column {
            Text(
                label,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(value, fontSize = 16.sp, lineHeight = 22.sp)
        }
    }
}

/** 把 [2,3,4,5,9,10,11] 压成「2~5,9~11」 */
private fun weeksRangeText(weeks: List<Int>): String {
    if (weeks.isEmpty()) return ""
    val sorted = weeks.distinct().sorted()
    val parts = mutableListOf<String>()
    var start = sorted.first()
    var prev = start
    for (w in sorted.drop(1)) {
        if (w == prev + 1) {
            prev = w
        } else {
            parts.add(if (start == prev) "$start" else "$start~$prev")
            start = w
            prev = w
        }
    }
    parts.add(if (start == prev) "$start" else "$start~$prev")
    return parts.joinToString(",") + "周"
}

/** 上课安排：每周次一行「1~5,9~19周 周一 第一节~第二节 乙103 李雪琳」 */
private fun scheduleTexts(courses: List<Course>): List<String> =
    courses.map { c ->
        val dayName = "周" + listOf("一", "二", "三", "四", "五", "六", "日")
            .getOrElse(c.dayOfWeek - 1) { "?" }
        val from = cnSection(c.startSection)
        val to = cnSection(c.startSection + c.sectionCount - 1)
        buildString {
            append(weeksRangeText(c.weeks).ifBlank { "全周" })
            append(' ')
            append(dayName)
            append(' ')
            append(if (from == to) from else "$from~$to")
            if (c.room.isNotBlank()) {
                append(' ')
                append(c.room)
            }
            if (c.teacher.isNotBlank()) {
                append(' ')
                append(c.teacher)
            }
        }
    }.distinct()

/** 1 → 第一节 */
private fun cnSection(s: Int): String = "第" + when (s) {
    1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"
    6 -> "六"; 7 -> "七"; 8 -> "八"; 9 -> "九"; 10 -> "十"
    11 -> "十一"; 12 -> "十二"; else -> "$s"
} + "节"

/** 2026-2027学年第一学期（按 termStartMonday 所在年份推） */
private fun termText(): String {
    val start = SchoolCalendar.termStartMonday
    val y = start.year
    val firstTerm = start.monthValue >= 8
    return if (firstTerm) "$y-${y + 1}学年第一学期" else "$y-${y + 1}学年第二学期"
}

/** 虚线分隔（与添加页同款，Compose 无内置） */
@Composable
private fun DashedDivider(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.outlineVariant
    androidx.compose.foundation.Canvas(modifier = modifier.height(1.dp)) {
        drawLine(
            color = color,
            start = androidx.compose.ui.geometry.Offset(0f, size.height / 2),
            end = androidx.compose.ui.geometry.Offset(size.width, size.height / 2),
            strokeWidth = size.height,
            pathEffect = androidx.compose.ui.graphics.PathEffect
                .dashPathEffect(floatArrayOf(8f, 8f), 0f),
        )
    }
}
