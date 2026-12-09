package com.yh.schedule.data

import android.content.Context
import androidx.room.withTransaction
import com.yh.schedule.CdutApp
import com.yh.schedule.core.BackupEvent
import com.yh.schedule.core.BackupPayload
import com.yh.schedule.core.BackupPrefs
import com.yh.schedule.core.Course
import com.yh.schedule.core.CourseMeta
import com.yh.schedule.core.Exam
import com.yh.schedule.core.GradeItem
import com.yh.schedule.core.QzClient
import com.yh.schedule.core.QzGradeParser
import com.yh.schedule.core.QzHtmlParser
import com.yh.schedule.core.QzTermParser
import com.yh.schedule.core.SchoolCalendar
import com.yh.schedule.core.SessionStore
import com.yh.schedule.core.TimeTableItem
import com.yh.schedule.core.TimeTableType
import com.yh.schedule.core.cloud.CloudPrefs
import com.yh.schedule.core.cloud.CloudSyncRepository
import com.yh.schedule.core.cloud.CloudTokenStore
import com.yh.schedule.core.cloud.CoursePayload
import com.yh.schedule.core.cloud.EventPayload
import com.yh.schedule.core.cloud.ExamPayload
import com.yh.schedule.core.cloud.SyncPayload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** 一次课表抓取落盘的结果，决定 UI 是否刷新、云是否推送、节流如何记账 */
enum class TimetableUpdate {
    /** 与缓存不同，已写入新数据 */
    CHANGED,

    /** 与缓存完全一致，未写库（可拉长下次自动抓取间隔） */
    UNCHANGED,

    /** 结果明显残缺（课程数远少于缓存），拒绝覆盖，旧课表保持不变 */
    REJECTED_PARTIAL,
}

/**
 * 统一仓库：按 SessionStore 的 demo 开关路由 Mock / 真实数据源。
 * 真实数据源当前为骨架（成理接口路径待联调校准），失败时回落 Mock 并置标记。
 */
class Repository(
    context: Context,
    private val app: CdutApp,
    private val store: SessionStore,
) {
    private val db = AppDb.get(context)
    private val qz = QzClient(app)
    private val eventDao = db.customEventDao()
    private val examDao = db.examRecordDao()

    /** 云同步：网络 + 令牌 + 冲突处理，UI 只跟它打交道 */
    val cloud: CloudSyncRepository by lazy {
        CloudSyncRepository(app, this, CloudTokenStore(app))
    }

    val demoMode: Flow<Boolean> = store.demoMode
    val loggedIn: Flow<Boolean> = store.loggedIn

    // ---------- 偏好设置（选项页） ----------

    /** 深色模式：system / light / dark */
    val themeMode: Flow<String> = store.themeMode

    /** 课表默认展开周末 */
    val showWeekendDefault: Flow<Boolean> = store.showWeekendDefault

    /** 聚焦页默认展开已过期事项 */
    val showOverdueDefault: Flow<Boolean> = store.showOverdueDefault

    /** 深色模式下是否强制网页深色 */
    val webViewDark: Flow<Boolean> = store.webViewDark

    /** 查询中心入口顺序（逗号分隔的 id） */
    val queryOrder: Flow<String> = store.queryOrder

    /** 课表方块透明度（1f = 不透明） */
    val courseAlpha: Flow<Float> = store.courseAlpha

    /** 课表方块文字缩放（1f = 默认） */
    val courseTextScale: Flow<Float> = store.courseTextScale

    /** 课表方块文字行距缩放（1f = 默认） */
    val courseLineScale: Flow<Float> = store.courseLineScale

    /** 时间选择器是否无限循环滚动 */
    val infiniteWheel: Flow<Boolean> = store.infiniteWheel

    /** 冷启动后是否自动刷新一次 CAS 登录 */
    val autoRefreshLogin: Flow<Boolean> = store.autoRefreshLogin

    /**
     * 后台自动刷新登录是否失败。
     * 只放内存：失败了让聚焦页提示重新登录；下次冷启动会再试一次，不需要持久化。
     */
    private val _autoRefreshFailed = MutableStateFlow(false)
    val autoRefreshFailed: StateFlow<Boolean> = _autoRefreshFailed.asStateFlow()

    fun setAutoRefreshFailed(failed: Boolean) {
        _autoRefreshFailed.value = failed
    }

    /**
     * WebView 会话链路互斥标记（只放内存）：
     * CAS 票据是一次性的，课表抓取、静默重登、登录页同时跑会互相抢 Cookie / 消费票据，
     * 表现为「重新登录失败 / 登录无效」。谁在跑谁置位，其余链路必须让位。
     */
    private val _scrapeBusy = MutableStateFlow(false)
    val scrapeBusy: StateFlow<Boolean> = _scrapeBusy.asStateFlow()

    private val _autoLoginBusy = MutableStateFlow(false)
    val autoLoginBusy: StateFlow<Boolean> = _autoLoginBusy.asStateFlow()

    fun setScrapeBusy(busy: Boolean) {
        _scrapeBusy.value = busy
    }

    fun setAutoLoginBusy(busy: Boolean) {
        _autoLoginBusy.value = busy
    }

    suspend fun setThemeMode(mode: String) = store.setThemeMode(mode)

    suspend fun setShowWeekendDefault(on: Boolean) = store.setShowWeekendDefault(on)

    suspend fun setShowOverdueDefault(on: Boolean) = store.setShowOverdueDefault(on)

    suspend fun setWebViewDark(on: Boolean) = store.setWebViewDark(on)

    suspend fun setQueryOrder(order: String) = store.setQueryOrder(order)

    suspend fun setCourseAlpha(value: Float) = store.setCourseAlpha(value)

    suspend fun setCourseTextScale(value: Float) = store.setCourseTextScale(value)

    suspend fun setCourseLineScale(value: Float) = store.setCourseLineScale(value)

    suspend fun setInfiniteWheel(on: Boolean) = store.setInfiniteWheel(on)

    suspend fun setAutoRefreshLogin(on: Boolean) = store.setAutoRefreshLogin(on)

    /** 登录：demo=true 直接进入演示模式；真实模式走 WebView 统一认证（见 CasLoginScreen） */
    suspend fun login(account: String, password: String, demo: Boolean): Result<Unit> {
        if (demo) {
            val newAccount = account.ifBlank { "演示用户" }
            // 日程归属账号：切到演示账号同样算换账号，上一个人的日程不得残留
            val prev = store.lastAccount()
            if (prev != null && prev != newAccount) eventDao.clearAll()
            store.markLoggedIn(newAccount, null, demo = true)
            return Result.success(Unit)
        }
        // 真实模式不在代码中处理密码（瑞数 WAF + RSA 加密 + 安全边界），
        // 统一改为 WebView 登录：CasLoginScreen 完成后调用 onWebLoginSuccess。
        return Result.failure(IllegalStateException("请使用统一认证 WebView 登录"))
    }

    /**
     * WebView 统一认证成功后：保存会话 Cookie 与账号密码，并置登录态。
     * account/password 为用户在原生输入框填写的值（用于下次自动填充，对齐原版 saveInput）。
     */
    suspend fun onWebLoginSuccess(
        casCookie: String,
        account: String = "",
        password: String = "",
        remember: Boolean = true,
    ) {
        // 必须在写入新账号之前比较：写完之后读到的永远都是刚保存的新账号
        val prevAccount = store.lastAccount()
        val switched = prevAccount != null && account.isNotBlank() && prevAccount != account

        // 换账号：旧课表不得残留（否则会看到上一个人的课表），
        // 同时清掉抓取节流标记，让聚焦页尽快抓新账号的课表。
        // 自定义日程同样归属账号，一并清空（日程是本地存储，无法随账号迁移）。
        // 同账号重登 / 「刷新登录状态」：一律保留上次抓到的课表 ——
        // 课表本身很稳定，重登成功但本次抓取失败时，清缓存只会让课表页平白变空。
        if (switched) {
            store.clearTimetable()
            resetScrapeGuard()
            eventDao.clearAll()
        }

        store.saveCasCookie(casCookie)
        // 记下本次登录用的是直连还是 VPN：切换网络后若方式变了，
        // 会话不通用，需要静默重登一次
        store.saveLoginAccessVpn(com.yh.schedule.core.WebConst.USE_VPN)
        if (account.isNotBlank()) {
            if (remember) store.saveCredentials(account, password)
            else store.clearCredentials()
        }
        store.markLoggedIn(
            account.ifBlank { "统一认证用户" },
            null,
            demo = false,
        )
        // 课表/成绩的真实数据均由 WebView 链路直接携带会话；
        // 此处保存的 Cookie 留作后续接入 OkHttp 数据源（如成绩查询）时复用。
    }

    /** 上次成功登录时用的接入方式；null = 旧版本未记录 */
    suspend fun loginAccessVpn(): Boolean? = store.loginAccessVpn()

    /** 静默重登成功后，把接入方式对齐到当前网络 */
    suspend fun markLoginAccessMode() = store.saveLoginAccessVpn(
        com.yh.schedule.core.WebConst.USE_VPN
    )

    /** 已保存的账号密码（用于登录页自动填充） */
    suspend fun savedCredentials(): Pair<String, String>? = store.credentials()

    /** 当前登录的账号（演示模式为「演示用户」）。仅用于选项页展示 */
    suspend fun currentAccount(): String? = store.account()

    /**
     * 退出登录。
     * 必须同时清掉抓取节流时间戳：logout() 会删除课表缓存，若节流标记还在，
     * 重新登录后聚焦页会认为「6 小时内刚抓过」而不自动抓取，表现为课表一直空白。
     */
    suspend fun logout() {
        store.logout()
        resetScrapeGuard()
    }

    /**
     * 课表：
     * - 演示模式 → Mock
     * - 真实模式 → 返回本地缓存（无缓存返回空列表，由 UI 触发 WebView 抓取）
     * 注意：真实数据由 TimetableScreen 内的隐藏 WebView 抓取后经 [cacheTimetable] 落盘，
     * 因为强智部署了瑞数防护，普通 HTTP 客户端直连会被 403。
     */
    suspend fun timetable(week: Int): List<Course> = withContext(Dispatchers.IO) {
        if (store.demoMode.first()) return@withContext MockData.timetable
        val cached = store.timetableJson()
        if (cached.isNullOrBlank()) return@withContext emptyList()
        runCatching { json.decodeFromString<List<Course>>(cached) }
            .getOrDefault(emptyList())
            .map { it.withSectionTime() }
    }

    /**
     * 作息时间以「节次」为准。
     *
     * 缓存里连 startTime/endTime 一起存了，作息表一改，旧缓存的时间就会过期；
     * 这里按 [QzHtmlParser.sectionTimeStart] 统一重算，改作息不必清缓存或重新登录。
     */
    /**
     * 晚课里**实际只上 2 节**的课程（教务对所有晚课都标「09-10节」，分不出节数，只能按名字认）。
     * 名单外的晚课一律按 3 节（21:35 下课）。以后发现别的 2 节晚课，往这里加名字即可。
     */
    private val EVENING_TWO_SECTION_COURSES = listOf("军事理论")

    private fun Course.withSectionTime(): Course {
        val start = QzHtmlParser.sectionTimeStart(startSection)
        val defaultEnd = QzHtmlParser.sectionTimeEnd(startSection + sectionCount - 1)
        val isEvening = startSection >= 9
        val twoSection = isEvening && EVENING_TWO_SECTION_COURSES.any { name.contains(it) }
        return copy(
            startTime = start,
            endTime = if (twoSection) "20:45" else defaultEnd,
        )
    }

    private val json = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /** 上次尝试抓课表的时间戳（ms），0 表示从未抓过 */
    /** 学期起始日自动校准开关 */
    val autoCalibrateTerm: Flow<Boolean> = store.autoCalibrateTerm

    suspend fun setAutoCalibrateTerm(on: Boolean) = store.setAutoCalibrateTerm(on)

    /** 课表配色模式：true=多彩，false=统一 */
    val colorfulCourses: Flow<Boolean> = store.colorfulCourses
    val reminderEnabled: Flow<Boolean> = store.reminderEnabled
    val reminderHour: Flow<Int> = store.reminderHour
    val reminderMinute: Flow<Int> = store.reminderMinute

    suspend fun setDemoMode(on: Boolean) = store.setDemoMode(on)
    suspend fun setReminderEnabled(on: Boolean) = store.setReminderEnabled(on)
    suspend fun setReminderTime(hour: Int, minute: Int) = store.setReminderTime(hour, minute)

    suspend fun setColorfulCourses(on: Boolean) = store.setColorfulCourses(on)

    /** 课程颜色覆盖：课程名 → 调色板索引 */
    val courseColors: Flow<Map<String, Int>> = store.courseColorOverrides

    suspend fun setCourseColor(courseName: String, index: Int) =
        store.setCourseColor(courseName, index)

    suspend fun lastScrapeAt(): Long = store.lastScrapeAt()

    /** 上次自动备份时间（ms），0 = 从未备份 */
    suspend fun lastAutoBackupAt(): Long = store.lastAutoBackupAt()

    suspend fun markAutoBackupAt(ms: Long) = store.markAutoBackupAt(ms)

    /**
     * 聚焦页是否应该自动抓课表（节流判断集中在这里）：
     * - **失败后 10 分钟内不重试**（旧逻辑失败也记 6 小时，登录成功后一旦
     *   首次抓取失败，用户会被锁在空课表里半天——2026-12-08 实测踩坑）
     * - 成功后按「连续无变化次数」退避：6h → 12h → 24h 封顶。
     *   课表一学期几乎不动，每次都全链路重抓（门户→SSO→课表页）纯属浪费时间和教务配额。
     */
    suspend fun shouldAutoScrape(): Boolean {
        val now = System.currentTimeMillis()
        val failedAt = store.lastScrapeFailedAt()
        if (failedAt != 0L && now - failedAt < 10 * 60 * 1000L) return false
        val last = store.lastScrapeAt()
        if (last == 0L) return true
        val unchanged = store.scrapeUnchangedCount()
        val windowMs = when {
            unchanged >= 3 -> 24L * 60 * 60 * 1000
            unchanged >= 1 -> 12L * 60 * 60 * 1000
            else -> 6L * 60 * 60 * 1000
        }
        return now - last > windowMs
    }

    /** 抓课表成功：成功节流生效，失败标记清零；unchanged=本次课表与缓存一致（拉长下次间隔） */
    suspend fun markScrapeSucceeded(unchanged: Boolean) =
        store.markScrapeSucceeded(System.currentTimeMillis(), unchanged)

    /** 抓课表失败：只记失败短节流，不影响成功时间戳 */
    suspend fun markScrapeFailed() = store.markScrapeFailed()

    /** 清除抓取标记，让下次进聚焦页重新自动抓（换账号后调用） */
    suspend fun resetScrapeGuard() = store.markScrapeAt(0L)

    /**
     * 保存 WebView 抓取并解析后的真实课表。
     *
     * @param weekOfTerm 教务页面探测到的「当前第几周」，0 表示没探测到。
     *   非 0 时用它反推学期第一周周一并持久化（见 [QzTermParser]），
     *   这样换学期不必再手改代码里的日期。
     */
    /**
     * 保存 WebView 抓取并解析后的真实课表。
     *
     * 两道防「课表消失 / 布局大变」的闸：
     * 1. **不完整拒绝覆盖**：新结果课程数不到缓存的一半，说明页面只渲染出一半
     *    或周次过滤不对，直接覆盖会让课表凭空少一半——拒绝写入，保留旧课表；
     * 2. **无变化跳过**：序列化结果与缓存逐字节相同就不写库、不触发学期校准、
     *    不刷新 UI，只由调用方拉长下次抓取间隔。
     *
     * @param weekOfTerm 教务页面探测到的「当前第几周」，0 表示没探测到。
     *   非 0 时用它反推学期第一周周一并持久化（见 [QzTermParser]），
     *   这样换学期不必再手改代码里的日期。
     */
    suspend fun cacheTimetable(courses: List<Course>, weekOfTerm: Int = 0): TimetableUpdate {
        val cached = store.timetableJson()
        val old = cached?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString<List<Course>>(it) }.getOrNull()
        }
        if (old != null && old.isNotEmpty() && courses.size * 2 < old.size &&
            old.toSet().containsAll(courses)
        ) {
            // 只有「新结果是旧课表的真子集且少于一半」才判残缺——页面只渲染出一半时正是这种形态；
            // 若包含新课程（换学期、调课重排），那是真实变化，不能拦。
            android.util.Log.w(
                "GradeScrape",
                "新抓 ${courses.size} 门全是旧 ${old.size} 门的子集，判定为残缺渲染，拒绝覆盖",
            )
            return TimetableUpdate.REJECTED_PARTIAL
        }
        val newJson = json.encodeToString(courses)
        if (newJson == cached) {
            android.util.Log.i("GradeScrape", "课表与缓存一致，跳过写入与校准")
            return TimetableUpdate.UNCHANGED
        }
        store.saveTimetableJson(newJson)

        val derived = QzTermParser.deriveTermStartMonday(weekOfTerm) ?: return TimetableUpdate.CHANGED
        val current = SchoolCalendar.termStartMonday
        android.util.Log.i(
            "QzTerm",
            "探测到周次=$weekOfTerm → 推出学期起始日=$derived，当前使用=$current",
        )
        // 灰度自动校准：页面周次很容易探测错，一次命中不敢直接覆盖（改坏了所有课都会算错周），
        // 因此要求「连续探测结果完全一致」才写库；候选值持久化，跨进程仍然有效。
        if (!store.autoCalibrateTerm.first()) {
            android.util.Log.i("QzTerm", "自动校准已关闭，跳过")
            return TimetableUpdate.CHANGED
        }
        // 与当前值相差超过 45 天：多半是周次误探测（换学期的合法跳变也会走到这里），
        // 因此可疑值要求连续 3 次一致才落库，正常值仍是 2 次。
        val farApart = QzTermParser.isFarApart(current, derived, maxDays = 45)
        val requiredHits = if (farApart) 3 else 2
        if (farApart) {
            android.util.Log.w("QzTerm", "与当前值相差超过 45 天，需连续 $requiredHits 次一致才校准")
        }
        val pending = store.termStartCandidate()
        if (pending?.first == derived.toString()) {
            val times = pending.second + 1
            if (times >= requiredHits) {
                store.saveTermStartMonday(derived.toString())
                SchoolCalendar.termStartMonday = derived
                store.clearTermStartCandidate()
                android.util.Log.i("QzTerm", "连续 $times 次一致，已校准学期起始日=$derived")
            } else {
                store.setTermStartCandidate(derived.toString(), times)
            }
        } else {
            store.setTermStartCandidate(derived.toString(), 1)
            android.util.Log.i("QzTerm", "记录候选学期起始日=$derived（等待下次确认）")
        }
        return TimetableUpdate.CHANGED
    }

    /** 读出已持久化的学期第一周周一（启动时调用，覆盖硬编码默认值） */
    suspend fun loadTermStartMonday(): java.time.LocalDate? {
        val saved = store.termStartMonday()
            ?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            ?: return null

        // 已存的值也要校验：上一版可能被探测错的周次写坏过。
        // 相差超过 45 天基本可以确定是坏值（同校同一学期内的校历调整不会这么大），
        // 直接回退到默认并纠正存储，否则课表会一直空着。
        val fallback = SchoolCalendar.DEFAULT_TERM_START_MONDAY
        if (QzTermParser.isFarApart(fallback, saved, maxDays = 45)) {
            android.util.Log.w("QzTerm", "已存的学期起始日 $saved 明显异常，回退到默认 $fallback")
            store.saveTermStartMonday(fallback.toString())
            SchoolCalendar.termStartMonday = fallback
            return fallback
        }
        SchoolCalendar.termStartMonday = saved
        return saved
    }

    /** 是否有真实课表缓存 */
    suspend fun hasCachedTimetable(): Boolean = !store.timetableJson().isNullOrBlank()

    /** 当前生效的学期第一周周一（展示用） */
    fun currentTermStartMonday(): LocalDate = SchoolCalendar.termStartMonday

    /**
     * 恢复默认学期起始日。
     * 只改本地缓存值与偏好，不重新抓课表；下次进入聚焦页会按新的周次重新拉取。
     */
    suspend fun resetTermStartMonday() {
        val default = SchoolCalendar.DEFAULT_TERM_START_MONDAY
        store.saveTermStartMonday(default.toString())
        SchoolCalendar.termStartMonday = default
    }

    /**
     * 清除课表缓存（用户主动操作）。
     * 同时清掉抓取节流标记，确保下次进入聚焦页会重新抓取当前账号的课表。
     */
    suspend fun clearTimetableCache() {
        store.clearTimetable()
        resetScrapeGuard()
    }

    /**
     * 导出备份：自定义日程 + 偏好，JSON 字符串。
     * 不导出账号、密码、Cookie、课表缓存。
     */
    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val events = eventDao.all().first().map { e ->
            BackupEvent(
                title = e.title,
                date = e.date,
                endDate = e.endDate,
                startTime = e.startTime,
                endTime = e.endTime,
                note = e.note,
                type = e.type,
                remark = e.remark,
            )
        }
        val prefs = BackupPrefs(
            themeMode = store.themeMode.first(),
            showWeekend = store.showWeekendDefault.first(),
            showOverdue = store.showOverdueDefault.first(),
            webViewDark = store.webViewDark.first(),
            queryOrder = store.queryOrder.first(),
            courseAlpha = store.courseAlpha.first(),
            courseTextScale = store.courseTextScale.first(),
            courseLineScale = store.courseLineScale.first(),
            infiniteWheel = store.infiniteWheel.first(),
            autoRefreshLogin = store.autoRefreshLogin.first(),
            termStartMonday = store.termStartMonday(),
        )
        json.encodeToString(BackupPayload(events = events, prefs = prefs))
    }

    /**
     * 从备份恢复：覆盖自定义日程与偏好。
     * 先校验并构造全部实体，再在事务里替换，避免恢复失败留下半套数据。
     */
    suspend fun importBackupJson(raw: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = json.decodeFromString<BackupPayload>(raw)
            require(payload.version == 1) { "不支持的备份版本：${payload.version}" }

            val entities = payload.events.map { e ->
                val start = LocalDate.parse(e.date)
                val end = if (e.endDate.isBlank()) start else LocalDate.parse(e.endDate)
                CustomEventEntity(
                    syncId = newSyncId(),
                    title = e.title,
                    date = start.toString(),
                    endDate = end.toString(),
                    startTime = e.startTime,
                    endTime = e.endTime,
                    note = e.note,
                    type = if (e.type == "DEADLINE") "DEADLINE" else "SCHEDULE",
                    remark = e.remark,
                    updatedAt = System.currentTimeMillis(),
                    dirty = true,
                )
            }

            db.withTransaction {
                eventDao.clearAll()
                entities.forEach { eventDao.insert(it) }
            }

            val p = payload.prefs
            store.setThemeMode(p.themeMode)
            store.setShowWeekendDefault(p.showWeekend)
            store.setShowOverdueDefault(p.showOverdue)
            store.setWebViewDark(p.webViewDark)
            store.setQueryOrder(p.queryOrder)
            store.setCourseAlpha(p.courseAlpha)
            store.setCourseTextScale(p.courseTextScale)
            store.setCourseLineScale(p.courseLineScale)
            store.setInfiniteWheel(p.infiniteWheel)
            store.setAutoRefreshLogin(p.autoRefreshLogin)
            p.termStartMonday?.let { iso ->
                runCatching { LocalDate.parse(iso) }.getOrNull()?.let { d ->
                    store.saveTermStartMonday(d.toString())
                    SchoolCalendar.termStartMonday = d
                }
            }
            Unit
        }
    }

    /**
     * 某周课表项：课程 + 自定义日程，合并为一组 [TimeTableItem]
     * （对齐参考源码 allToTimeTableData() 的叠加顺序：课程 + FOCUS + EXAM）。
     *
     * 注意：必须在这里按周过滤，否则每周都会画出全部课程。
     */
    suspend fun timetableItems(week: Int): List<TimeTableItem> = withContext(Dispatchers.IO) {
        val courses = timetable(week)
            .filter { SchoolCalendar.courseInWeek(it, week) }
            .map { it.toTimeTableItem() }
        courses + eventsInWeek(week)
    }

    /** 本周的自定义日程 → 课表项（**跨天日程按天拆分**，同源码 focusToTimeTableData 逻辑） */
    private suspend fun eventsInWeek(week: Int): List<TimeTableItem> {
        val monday = SchoolCalendar.termStartMonday.plusWeeks((week - 1).toLong())
        val sunday = monday.plusDays(6)
        val fmt = DateTimeFormatter.ISO_LOCAL_DATE
        val rows = runCatching {
            eventDao.range(fmt.format(monday), fmt.format(sunday)).first()
        }.getOrDefault(emptyList())

        val out = mutableListOf<TimeTableItem>()
        for (e in rows) {
            val start = runCatching { LocalDate.parse(e.date) }.getOrNull() ?: continue
            val end = runCatching { LocalDate.parse(e.endDate) }.getOrNull() ?: start

            var d = if (start.isBefore(monday)) monday else start
            val last = if (end.isAfter(sunday)) sunday else end
            if (last.isBefore(monday) || d.isAfter(sunday)) continue

            while (!d.isAfter(last)) {
                val isFirst = d == start
                val isLast = d == end
                out.add(
                    TimeTableItem(
                        type = TimeTableType.FOCUS,
                        name = e.title,
                        dayOfWeek = d.dayOfWeek.value,
                        // 跨天：非首日从 08:00 起，非末日到 22:00 止
                        startTime = if (isFirst) e.startTime else "08:00",
                        endTime = if (isLast) e.endTime else "22:00",
                        place = e.note.ifBlank { null },
                        teacher = null,
                        eventId = e.id,
                    )
                )
                d = d.plusDays(1)
            }
        }
        return out
    }

    private fun Course.toTimeTableItem() = TimeTableItem(
        type = TimeTableType.COURSE,
        name = name,
        dayOfWeek = dayOfWeek,
        startTime = startTime,
        endTime = endTime,
        place = room.ifBlank { null },
        teacher = teacher.ifBlank { null },
    )

    suspend fun exams(): List<Exam> = withContext(Dispatchers.IO) {
        if (store.demoMode.first()) return@withContext MockData.exams
        // 真实数据来自 WebView 抓取后落库（见 cacheExams），读不到就是空列表
        examDao.all()
            .mapNotNull { e ->
                val date = runCatching { LocalDate.parse(e.examDate) }.getOrNull()
                    ?: return@mapNotNull null
                Exam(course = e.course, date = date, timeRange = e.timeRange, room = e.room)
            }
            .sortedBy { it.date }
    }

    /** 保存 WebView 抓取并结构化后的考试安排；整表替换，避免旧学期的考试残留 */
    suspend fun cacheExams(list: List<Exam>) = withContext(Dispatchers.IO) {
        examDao.clear()
        if (list.isNotEmpty()) {
            examDao.insertAll(
                list.map {
                    ExamRecordEntity(
                        course = it.course,
                        examDate = it.date.toString(),
                        timeRange = it.timeRange,
                        room = it.room,
                    )
                }
            )
        }
    }

    suspend fun grades(): List<GradeItem> = withContext(Dispatchers.IO) {
        if (store.demoMode.first()) return@withContext MockData.grades
        // 真实模式：会话只存在于 WebView，OkHttp 直连教务必然拿不到成绩；
        // 失败时返回空列表，绝不回退到演示成绩冒充真实数据（成绩页会显示空态提示）。
        qz.grades().getOrDefault(emptyList())
    }

    /**
     * 课程名 → 课程附加信息（学分/性质/编号）。演示模式用演示成绩（性质/编号演示数据没有，留空）；
     * 真实模式读隐藏 WebView 从成绩查询页抓来并落盘的映射（见 [cacheCourseMeta]），没抓过就是空 map。
     */
    suspend fun courseMeta(): Map<String, CourseMeta> = withContext(Dispatchers.IO) {
        if (store.demoMode.first()) {
            MockData.grades.associate {
                QzGradeParser.normalizeName(it.course) to CourseMeta(credit = it.credit)
            }
        } else {
            store.courseMeta()
        }
    }

    /** 保存 WebView 抓取并解析后的课程附加信息；整表合并，同名课以新值为准 */
    suspend fun cacheCourseMeta(map: Map<String, CourseMeta>) {
        if (map.isEmpty()) return
        store.saveCourseMeta(map)
    }

    // ---------- 自定义日程（本地 Room，两种模式一致） ----------

    fun customEvents(): Flow<List<com.yh.schedule.core.CustomEvent>> =
        eventDao.all().map { list -> list.map { it.toModel() } }

    suspend fun eventsOfDate(date: LocalDate): Flow<List<com.yh.schedule.core.CustomEvent>> {
        val key = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        return eventDao.range(key, key).map { list -> list.map { it.toModel() } }
    }

    /** 添加/更新日程（字段对齐原版 AddEventUI）；返回新行 id */
    suspend fun addEvent(e: com.yh.schedule.core.CustomEvent): Long =
        eventDao.insert(
            CustomEventEntity(
                syncId = newSyncId(),
                title = e.title,
                date = e.date.format(DateTimeFormatter.ISO_LOCAL_DATE),
                endDate = e.endDate.format(DateTimeFormatter.ISO_LOCAL_DATE),
                startTime = e.startTime,
                endTime = e.endTime,
                note = e.note,
                type = e.type.name,
                remark = e.remark,
                updatedAt = System.currentTimeMillis(),
                dirty = true,
            )
        )

    /** 更新日程（编辑，对齐原版 AddEventDestination 的编辑模式） */
    suspend fun updateEvent(e: com.yh.schedule.core.CustomEvent) {
        if (e.id <= 0) return
        val existing = eventDao.byId(e.id) ?: return
        eventDao.update(
            existing.copy(
                title = e.title,
                date = e.date.format(DateTimeFormatter.ISO_LOCAL_DATE),
                endDate = e.endDate.format(DateTimeFormatter.ISO_LOCAL_DATE),
                startTime = e.startTime,
                endTime = e.endTime,
                note = e.note,
                type = e.type.name,
                remark = e.remark,
                updatedAt = System.currentTimeMillis(),
                dirty = true,
            )
        )
    }

    suspend fun removeEvent(id: Long) =
        eventDao.softDelete(id, System.currentTimeMillis())

    // ---------- 云同步：快照构建 / 应用 ----------

    /**
     * 构建整包快照：课表 + 30 天内自定义日程（含删除墓碑）+ 考试 + 偏好。
     * 不包含账号、密码、Cookie、成绩。
     */
    suspend fun buildSyncPayload(): SyncPayload = withContext(Dispatchers.IO) {
        val courses = runCatching {
            json.decodeFromString<List<Course>>(store.timetableJson().orEmpty())
        }.getOrDefault(emptyList()).map { it.withSectionTime() }

        val events = eventDao.syncRows(System.currentTimeMillis() - TOMBSTONE_TTL_MS)
        val exams = examDao.all()

        val prefs = CloudPrefs(
            themeMode = store.themeMode.first(),
            showWeekend = store.showWeekendDefault.first(),
            showOverdue = store.showOverdueDefault.first(),
            webViewDark = store.webViewDark.first(),
            queryOrder = store.queryOrder.first(),
            courseAlpha = store.courseAlpha.first().toDouble(),
            courseTextScale = store.courseTextScale.first().toDouble(),
            courseLineScale = store.courseLineScale.first().toDouble(),
            infiniteWheel = store.infiniteWheel.first(),
            autoRefreshLogin = store.autoRefreshLogin.first(),
            colorfulCourses = store.colorfulCourses.first(),
            termStartMonday = store.termStartMonday(),
            reminderEnabled = store.reminderEnabled.first(),
            reminderHour = store.reminderHour.first(),
            reminderMinute = store.reminderMinute.first(),
        )

        SyncPayload(
            termStartMonday = prefs.termStartMonday,
            courses = courses.map {
                CoursePayload(
                    name = it.name,
                    room = it.room,
                    teacher = it.teacher,
                    dayOfWeek = it.dayOfWeek,
                    startSection = it.startSection,
                    sectionCount = it.sectionCount,
                    startWeek = it.startWeek,
                    endWeek = it.endWeek,
                    weekParity = it.weekParity,
                    startTime = it.startTime,
                    endTime = it.endTime,
                    weeks = it.weeks,
                )
            },
            events = events.map {
                EventPayload(
                    syncId = it.syncId,
                    title = it.title,
                    date = it.date,
                    endDate = it.endDate,
                    startTime = it.startTime,
                    endTime = it.endTime,
                    note = it.note,
                    type = it.type,
                    remark = it.remark,
                    updatedAt = it.updatedAt,
                    deleted = it.deleted,
                )
            },
            exams = exams.map {
                ExamPayload(
                    course = it.course,
                    date = it.examDate,
                    timeRange = it.timeRange,
                    room = it.room,
                )
            },
            prefs = prefs,
        )
    }

    /**
     * 应用云端快照（覆盖本地课表/日程/考试/偏好）。
     * 调用方负责先导出本地备份，并在成功后更新 lastSyncedVersion。
     */
    suspend fun applySyncPayload(payload: SyncPayload) = withContext(Dispatchers.IO) {
        val courses = payload.courses.map {
            Course(
                name = it.name,
                room = it.room,
                teacher = it.teacher,
                dayOfWeek = it.dayOfWeek.coerceIn(1, 7),
                startSection = it.startSection.coerceIn(1, 12),
                sectionCount = it.sectionCount.coerceIn(1, 12),
                startWeek = it.startWeek,
                endWeek = it.endWeek,
                weekParity = it.weekParity.coerceIn(0, 2),
                startTime = it.startTime,
                endTime = it.endTime,
                weeks = it.weeks,
            )
        }
        store.saveTimetableJson(json.encodeToString(courses))

        val prefs = payload.prefs
        val term = payload.termStartMonday ?: prefs.termStartMonday
        if (!term.isNullOrBlank()) {
            runCatching { LocalDate.parse(term) }.getOrNull()?.let { d ->
                store.saveTermStartMonday(d.toString())
                SchoolCalendar.termStartMonday = d
            }
        }

        val now = System.currentTimeMillis()
        db.withTransaction {
            eventDao.clearAll()
            eventDao.insertAll(
                payload.events.map {
                    CustomEventEntity(
                        syncId = it.syncId,
                        title = it.title,
                        date = it.date,
                        endDate = it.endDate,
                        startTime = it.startTime,
                        endTime = it.endTime,
                        note = it.note,
                        type = it.type,
                        remark = it.remark,
                        updatedAt = if (it.updatedAt > 0) it.updatedAt else now,
                        deleted = it.deleted,
                        dirty = false,
                    )
                }
            )
            examDao.clear()
            examDao.insertAll(
                payload.exams.map {
                    ExamRecordEntity(
                        course = it.course,
                        examDate = it.date,
                        timeRange = it.timeRange,
                        room = it.room,
                    )
                }
            )
        }

        store.setThemeMode(
            prefs.themeMode.takeIf { it == "system" || it == "light" || it == "dark" } ?: "system"
        )
        store.setShowWeekendDefault(prefs.showWeekend)
        store.setShowOverdueDefault(prefs.showOverdue)
        store.setWebViewDark(prefs.webViewDark)
        store.setQueryOrder(prefs.queryOrder)
        store.setCourseAlpha(prefs.courseAlpha.toFloat().coerceIn(0f, 1f))
        store.setCourseTextScale(prefs.courseTextScale.toFloat().coerceIn(0.5f, 2f))
        store.setCourseLineScale(prefs.courseLineScale.toFloat().coerceIn(0.5f, 2f))
        store.setInfiniteWheel(prefs.infiniteWheel)
        store.setAutoRefreshLogin(prefs.autoRefreshLogin)
        store.setColorfulCourses(prefs.colorfulCourses)
        store.setReminderEnabled(prefs.reminderEnabled)
        store.setReminderTime(prefs.reminderHour, prefs.reminderMinute)
    }

    /** 冲突前自保：把本地数据导出到 files/cloud-backups，最多留 3 份 */
    suspend fun writeCloudBackup(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = java.io.File(app.filesDir, "cloud-backups").apply { mkdirs() }
            val file = java.io.File(dir, "backup-${System.currentTimeMillis()}.json")
            file.writeText(exportBackupJson())
            dir.listFiles()
                ?.sortedByDescending { it.lastModified() }
                ?.drop(3)
                ?.forEach { it.delete() }
            file.absolutePath
        }.getOrNull()
    }

    private fun newSyncId(): String {
        val bytes = ByteArray(16)
        SYNC_RANDOM.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun CustomEventEntity.toModel() = com.yh.schedule.core.CustomEvent(
        id = id,
        title = title,
        date = LocalDate.parse(date),
        endDate = runCatching { LocalDate.parse(endDate) }
            .getOrDefault(LocalDate.parse(date)),
        startTime = startTime,
        endTime = endTime,
        note = note,
        type = runCatching { com.yh.schedule.core.EventType.valueOf(type) }
            .getOrDefault(com.yh.schedule.core.EventType.SCHEDULE),
        remark = remark,
    )

    private companion object {
        /** 删除墓碑保留 30 天：足够两台设备完成一轮同步 */
        const val TOMBSTONE_TTL_MS = 30L * 24 * 60 * 60 * 1000
        val SYNC_RANDOM = java.security.SecureRandom()
    }
}
