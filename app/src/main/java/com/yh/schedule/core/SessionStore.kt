package com.yh.schedule.core

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore by preferencesDataStore(name = "session")

/**
 * 会话/登录态存储。
 *
 * 安全说明：凭据存于应用私有目录的 DataStore，密码已通过 [CredentialCipher]
 * （Android Keystore + AES/GCM）加密后再落盘，不留明文。
 */
class SessionStore(private val context: Context) {

    companion object {
        private val KEY_DEMO_MODE = booleanPreferencesKey("demo_mode")
        private val KEY_LOGGED_IN = booleanPreferencesKey("logged_in")
        private val KEY_ACCOUNT = stringPreferencesKey("account")
        private val KEY_PASSWORD = stringPreferencesKey("password")
        /**
         * 上一次成功登录的账号。登出 / 取消记住密码时都不删除，
         * 专门用于判断「是否换了账号」，从而决定要不要清掉课表缓存与自定义日程。
         * 不能拿 KEY_ACCOUNT 代替：logout() 和 clearCredentials() 都会把它删掉。
         */
        private val KEY_LAST_ACCOUNT = stringPreferencesKey("last_account")
        private val KEY_JW_COOKIE = stringPreferencesKey("jw_cookie")
        private val KEY_CAS_TGC = stringPreferencesKey("cas_tgc")
        private val KEY_TIMETABLE_JSON = stringPreferencesKey("timetable_json")

        /** 学期第一周周一（ISO yyyy-MM-dd），由教务页面探测到的周次反推而来 */
        private val KEY_TERM_START = stringPreferencesKey("term_start_monday")

        /** 上次尝试抓课表的时间戳（ms）。0 / 不存在 = 从未抓过 */
        private val KEY_LAST_SCRAPE = longPreferencesKey("last_scrape_at")

        /** 上次抓课表失败的时间戳（ms）。0 / 不存在 = 最近没有失败；用于失败后的短节流 */
        private val KEY_LAST_SCRAPE_FAIL = longPreferencesKey("last_scrape_fail_at")

        /**
         * 连续「抓取成功但课表无变化」的次数。
         * 课表一学期几乎不动，每次都全链路重抓纯属浪费；无变化时用它拉长自动抓取间隔。
         */
        private val KEY_SCRAPE_UNCHANGED = intPreferencesKey("scrape_unchanged_count")

        /** 上次自动备份的时间戳（ms）。0 / 不存在 = 从未备份 */
        private val KEY_LAST_AUTO_BACKUP = longPreferencesKey("last_auto_backup_at")

        /** 课程颜色覆盖：JSON 的 {课程名: 调色板索引} */
        private val KEY_COURSE_COLORS = stringPreferencesKey("course_color_overrides")

        /** 课程附加信息映射：JSON 的 {归一化课程名: CourseMeta}，来自成绩查询页（隐藏 WebView 抓取） */
        private val KEY_COURSE_META = stringPreferencesKey("course_meta_json")

        /** 课表配色模式：true=多彩，false=统一 */
        private val KEY_COLORFUL_COURSES = booleanPreferencesKey("colorful_courses")

        /** 学期起始日自动校准开关（默认开：要求连续两次探测一致才落库） */
        private val KEY_AUTO_CALIBRATE_TERM = booleanPreferencesKey("auto_calibrate_term")

        /** 学期起始日候选值，格式 "yyyy-MM-dd|次数" */
        private val KEY_TERM_CANDIDATE = stringPreferencesKey("term_start_candidate")

        // ---------- 偏好设置 ----------

        /** 深色模式：system / light / dark */
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")

        /** 课表默认展开周末（5/7 天开关的默认值） */
        private val KEY_SHOW_WEEKEND = booleanPreferencesKey("default_show_weekend")

        /** 聚焦页默认展开「已过期」事项 */
        private val KEY_SHOW_OVERDUE = booleanPreferencesKey("default_show_overdue")

        /** 深色模式下是否强制网页内容转为深色 */
        private val KEY_WEBVIEW_DARK = booleanPreferencesKey("webview_dark")

        /** 查询中心入口顺序：逗号分隔的入口 id；空串表示默认顺序 */
        private val KEY_QUERY_ORDER = stringPreferencesKey("query_order")

        /** 课表方块透明度（1f = 不透明） */
        private val KEY_COURSE_ALPHA = floatPreferencesKey("course_block_alpha")

        /** 课表方块文字缩放（1f = 默认） */
        private val KEY_COURSE_TEXT_SCALE = floatPreferencesKey("course_text_scale")

        /** 课表方块文字行距缩放（1f = 默认） */
        private val KEY_COURSE_LINE_SCALE = floatPreferencesKey("course_line_scale")

        /** 时间选择器是否无限循环滚动 */
        private val KEY_INFINITE_WHEEL = booleanPreferencesKey("infinite_wheel")

        /** 冷启动后是否用已保存的账密在后台自动刷新一次 CAS 登录 */
        private val KEY_AUTO_REFRESH_LOGIN = booleanPreferencesKey("auto_refresh_login")

        /** 上次成功登录时使用的接入方式：true=WebVPN，false=校园网直连。旧版本没有该键 */
        private val KEY_LOGIN_ACCESS_VPN = booleanPreferencesKey("login_access_vpn")

        /** 上课/考试日历提醒开关与提醒时间（默认 22:00） */
        private val KEY_REMINDER_ENABLED = booleanPreferencesKey("reminder_enabled")
        private val KEY_REMINDER_HOUR = intPreferencesKey("reminder_hour")
        private val KEY_REMINDER_MINUTE = intPreferencesKey("reminder_minute")
    }

    val demoMode: Flow<Boolean> = context.dataStore.data.map { it[KEY_DEMO_MODE] ?: true }
    val loggedIn: Flow<Boolean> = context.dataStore.data.map { it[KEY_LOGGED_IN] ?: false }

    /** 深色模式偏好：system / light / dark */
    val themeMode: Flow<String> = context.dataStore.data.map { it[KEY_THEME_MODE] ?: "system" }

    /** 课表是否默认展开周末 */
    val showWeekendDefault: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_SHOW_WEEKEND] ?: false }

    /** 聚焦页是否默认展开已过期事项 */
    val showOverdueDefault: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_SHOW_OVERDUE] ?: false }

    /** 深色模式下是否强制网页深色（默认关，避免浅色模式被意外染色） */
    val webViewDark: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_WEBVIEW_DARK] ?: false }

    /** 查询中心入口顺序；空串表示默认顺序 */
    val queryOrder: Flow<String> = context.dataStore.data.map { it[KEY_QUERY_ORDER] ?: "" }

    /** 课表方块透明度（1f = 不透明） */
    val courseAlpha: Flow<Float> =
        context.dataStore.data.map { it[KEY_COURSE_ALPHA] ?: 1f }

    /** 课表方块文字缩放（1f = 默认） */
    val courseTextScale: Flow<Float> =
        context.dataStore.data.map { it[KEY_COURSE_TEXT_SCALE] ?: 1f }

    /** 课表方块文字行距缩放（1f = 默认） */
    val courseLineScale: Flow<Float> =
        context.dataStore.data.map { it[KEY_COURSE_LINE_SCALE] ?: 1f }

    /** 时间选择器是否无限循环滚动 */
    val infiniteWheel: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_INFINITE_WHEEL] ?: true }

    /** 冷启动后是否自动刷新一次 CAS 登录（默认关，按需开启） */
    val autoRefreshLogin: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_AUTO_REFRESH_LOGIN] ?: false }

    /** 上次成功登录时的接入方式；null = 旧版本未记录 */
    suspend fun loginAccessVpn(): Boolean? =
        context.dataStore.data.first()[KEY_LOGIN_ACCESS_VPN]

    suspend fun saveLoginAccessVpn(on: Boolean) {
        context.dataStore.edit { it[KEY_LOGIN_ACCESS_VPN] = on }
    }

    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[KEY_THEME_MODE] = mode }
    }

    suspend fun setShowWeekendDefault(on: Boolean) {
        context.dataStore.edit { it[KEY_SHOW_WEEKEND] = on }
    }

    suspend fun setShowOverdueDefault(on: Boolean) {
        context.dataStore.edit { it[KEY_SHOW_OVERDUE] = on }
    }

    suspend fun setWebViewDark(on: Boolean) {
        context.dataStore.edit { it[KEY_WEBVIEW_DARK] = on }
    }

    suspend fun setQueryOrder(order: String) {
        context.dataStore.edit { it[KEY_QUERY_ORDER] = order }
    }

    suspend fun setCourseAlpha(value: Float) {
        context.dataStore.edit { it[KEY_COURSE_ALPHA] = value.coerceIn(0.3f, 1f) }
    }

    suspend fun setCourseTextScale(value: Float) {
        context.dataStore.edit { it[KEY_COURSE_TEXT_SCALE] = value.coerceIn(0.75f, 1.35f) }
    }

    suspend fun setCourseLineScale(value: Float) {
        context.dataStore.edit { it[KEY_COURSE_LINE_SCALE] = value.coerceIn(0.85f, 1.6f) }
    }

    suspend fun setInfiniteWheel(on: Boolean) {
        context.dataStore.edit { it[KEY_INFINITE_WHEEL] = on }
    }

    suspend fun setAutoRefreshLogin(on: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_REFRESH_LOGIN] = on }
    }

    suspend fun setDemoMode(on: Boolean) {
        context.dataStore.edit {
            it[KEY_DEMO_MODE] = on
            if (!on && it[KEY_ACCOUNT] == "演示用户") {
                it[KEY_LOGGED_IN] = false
                it.remove(KEY_ACCOUNT)
            }
            if (!on && it[KEY_LAST_ACCOUNT] == "演示用户") it.remove(KEY_LAST_ACCOUNT)
        }
    }

    suspend fun markLoggedIn(account: String, password: String?, demo: Boolean) {
        context.dataStore.edit {
            it[KEY_LOGGED_IN] = true
            it[KEY_DEMO_MODE] = demo
            if (account.isNotEmpty()) {
                it[KEY_ACCOUNT] = account
                it[KEY_LAST_ACCOUNT] = account
            }
            if (password != null) it[KEY_PASSWORD] = password
        }
    }

    suspend fun logout() {
        context.dataStore.edit {
            it[KEY_LOGGED_IN] = false
            it.remove(KEY_JW_COOKIE)
            it.remove(KEY_CAS_TGC)
            it.remove(KEY_ACCOUNT)
            it.remove(KEY_PASSWORD)
            it.remove(KEY_TIMETABLE_JSON) // 切换账号后旧课表不得残留
            it.remove(KEY_TERM_START)     // 学期起始日也要清：否则换学期后周次全错
        }
    }

    /** 缓存的真实课表（JSON），用于离线展示与首屏秒开 */
    suspend fun saveTimetableJson(json: String) {
        context.dataStore.edit { it[KEY_TIMETABLE_JSON] = json }
    }

    suspend fun timetableJson(): String? =
        context.dataStore.data.first()[KEY_TIMETABLE_JSON]

    /** 课程附加信息（归一化课程名 → 学分/性质/编号），来自成绩查询页 */
    suspend fun courseMeta(): Map<String, CourseMeta> {
        val raw = context.dataStore.data.first()[KEY_COURSE_META]
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            Json.decodeFromString<Map<String, CourseMeta>>(raw)
        }.getOrDefault(emptyMap())
    }

    /**
     * 合并写入课程附加信息（同名课以新值为准，旧键保留）。
     * 不能整表替换：选课结果里个别行（多教师合并单元格）可能本轮解析失败，
     * 整表替换会把之前抓到的课程冲掉。
     */
    suspend fun saveCourseMeta(map: Map<String, CourseMeta>) {
        if (map.isEmpty()) return
        context.dataStore.edit { prefs ->
            val old = prefs[KEY_COURSE_META]?.let {
                runCatching { Json.decodeFromString<Map<String, CourseMeta>>(it) }.getOrNull()
            } ?: emptyMap()
            prefs[KEY_COURSE_META] = Json.encodeToString(old + map)
        }
    }

    /** 当前保存的账号（可能为 null/空）。用于登录时判断是否换了账号 */
    suspend fun account(): String? =
        context.dataStore.data.first()[KEY_ACCOUNT]

    /** 上一次成功登录的账号，登出后仍保留。换账号判断请用这个，不要用 [account] */
    suspend fun lastAccount(): String? =
        context.dataStore.data.first()[KEY_LAST_ACCOUNT]

    /** 清掉缓存的课表。只在确实换了账号时调用；同账号重登必须保留旧课表 */
    suspend fun clearTimetable() {
        context.dataStore.edit { it.remove(KEY_TIMETABLE_JSON) }
    }

    /** 学期第一周周一；没解析出来时返回 null */
    suspend fun termStartMonday(): String? =
        context.dataStore.data.first()[KEY_TERM_START]

    suspend fun saveTermStartMonday(iso: String) {
        context.dataStore.edit { it[KEY_TERM_START] = iso }
    }

    /** 上次尝试抓课表的时间戳；0 表示从未抓过 */
    suspend fun lastScrapeAt(): Long =
        context.dataStore.data.first()[KEY_LAST_SCRAPE] ?: 0L

    suspend fun markScrapeAt(ms: Long) {
        context.dataStore.edit {
            it[KEY_LAST_SCRAPE] = ms
            // 清节流标记（换账号 / 用户主动清缓存）时退避计数一并归零，下次立即重抓
            if (ms == 0L) it.remove(KEY_SCRAPE_UNCHANGED)
        }
    }

    /**
     * 抓课表成功：记录成功时刻，并清掉失败标记。
     * @param unchanged 本次抓到的课表与缓存完全一致 → 退避计数 +1（自动抓取间隔逐级拉长）；
     *                  有变化 → 归零，恢复最短间隔紧盯变化。
     */
    suspend fun markScrapeSucceeded(ms: Long, unchanged: Boolean) {
        context.dataStore.edit {
            it[KEY_LAST_SCRAPE] = ms
            it[KEY_LAST_SCRAPE_FAIL] = 0L
            it[KEY_SCRAPE_UNCHANGED] = if (unchanged) (it[KEY_SCRAPE_UNCHANGED] ?: 0) + 1 else 0
        }
    }

    suspend fun scrapeUnchangedCount(): Int =
        context.dataStore.data.first()[KEY_SCRAPE_UNCHANGED] ?: 0

    /** 抓课表失败：单独记失败时刻，供失败短节流判断 */
    suspend fun markScrapeFailed() {
        context.dataStore.edit { it[KEY_LAST_SCRAPE_FAIL] = System.currentTimeMillis() }
    }

    suspend fun lastScrapeFailedAt(): Long =
        context.dataStore.data.first()[KEY_LAST_SCRAPE_FAIL] ?: 0L

    /** 上次自动备份时间（ms）。0 = 从未备份 */
    suspend fun lastAutoBackupAt(): Long =
        context.dataStore.data.first()[KEY_LAST_AUTO_BACKUP] ?: 0L

    suspend fun markAutoBackupAt(ms: Long) {
        context.dataStore.edit { it[KEY_LAST_AUTO_BACKUP] = ms }
    }

    /** 学期起始日自动校准 */
    val autoCalibrateTerm: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_AUTO_CALIBRATE_TERM] ?: true }

    suspend fun setAutoCalibrateTerm(on: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_CALIBRATE_TERM] = on }
    }

    /** 学期起始日候选值：日期 + 已连续命中次数 */
    suspend fun termStartCandidate(): Pair<String, Int>? {
        val raw = context.dataStore.data.first()[KEY_TERM_CANDIDATE] ?: return null
        val parts = raw.split('|')
        val count = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return parts[0] to count
    }

    suspend fun setTermStartCandidate(date: String, count: Int) {
        context.dataStore.edit { it[KEY_TERM_CANDIDATE] = "$date|$count" }
    }

    suspend fun clearTermStartCandidate() {
        context.dataStore.edit { it.remove(KEY_TERM_CANDIDATE) }
    }

    /** 课程配色模式：true=多彩（按课程取色），false=统一配色 */
    val colorfulCourses: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_COLORFUL_COURSES] ?: true }

    suspend fun setColorfulCourses(on: Boolean) {
        context.dataStore.edit { it[KEY_COLORFUL_COURSES] = on }
    }

    // ---------- 上课/考试提醒 ----------

    val reminderEnabled: Flow<Boolean> =
        context.dataStore.data.map { it[KEY_REMINDER_ENABLED] ?: false }

    val reminderHour: Flow<Int> = context.dataStore.data.map { it[KEY_REMINDER_HOUR] ?: 22 }

    val reminderMinute: Flow<Int> = context.dataStore.data.map { it[KEY_REMINDER_MINUTE] ?: 0 }

    suspend fun setReminderEnabled(on: Boolean) {
        context.dataStore.edit { it[KEY_REMINDER_ENABLED] = on }
    }

    /** 非法时间按 22:00 兜底，避免写进 25 点这种值 */
    suspend fun setReminderTime(hour: Int, minute: Int) {
        val h = if (hour in 0..23) hour else 22
        val m = if (minute in 0..59) minute else 0
        context.dataStore.edit {
            it[KEY_REMINDER_HOUR] = h
            it[KEY_REMINDER_MINUTE] = m
        }
    }

    /** 课程颜色覆盖：{课程名: 调色板索引}，随 DataStore 变化实时刷新 */
    val courseColorOverrides: Flow<Map<String, Int>> =
        context.dataStore.data.map { prefs -> parseColorOverrides(prefs[KEY_COURSE_COLORS]) }

    suspend fun setCourseColor(courseName: String, index: Int) {
        val current = parseColorOverrides(
            context.dataStore.data.first()[KEY_COURSE_COLORS]
        ).toMutableMap()
        current[courseName] = index
        context.dataStore.edit {
            it[KEY_COURSE_COLORS] = Json.encodeToString(current)
        }
    }

    private fun parseColorOverrides(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching { Json.decodeFromString<Map<String, Int>>(raw) }
            .getOrDefault(emptyMap())
    }

    /** WebView 统一认证登录成功后提取的 CAS 域 Cookie（含 TGC） */
    suspend fun saveCasCookie(cookie: String) {
        context.dataStore.edit { it[KEY_CAS_TGC] = cookie }
    }

    /** 明/密文以该前缀区分：老版本存的是明文，读到后顺手升级成密文 */
    private val ENC_PREFIX = "enc:"

    suspend fun credentials(): Pair<String, String>? {
        val p = context.dataStore.data.first()
        val a = p[KEY_ACCOUNT] ?: return null
        val pw = p[KEY_PASSWORD] ?: return null
        if (a.isBlank() || pw.isBlank()) return null

        // 新格式：enc:密文；老格式：明文。解密失败时按明文处理（换机/密钥被清都走这条）
        if (pw.startsWith(ENC_PREFIX)) {
            val plain = CredentialCipher.decrypt(pw.removePrefix(ENC_PREFIX))
            return if (plain != null) a to plain else null
        }
        // 读到老明文 → 静默升级为密文，下次读到的就是加密的
        CredentialCipher.encrypt(pw)?.let { enc ->
            context.dataStore.edit { it[KEY_PASSWORD] = ENC_PREFIX + enc }
        }
        return a to pw
    }

    /** 保存账号密码（对齐原版 saveInput：登录成功后落盘，下次自动填充） */
    suspend fun saveCredentials(account: String, password: String) {
        // 密码走 Keystore 加密；加密失败（极少数定制 ROM）才降级明文，并在值里不留标记以便下次重试
        val stored = CredentialCipher.encrypt(password)?.let { ENC_PREFIX + it } ?: password
        context.dataStore.edit {
            it[KEY_ACCOUNT] = account
            it[KEY_PASSWORD] = stored
        }
    }

    /** 清除已保存的账号密码（用户取消「记住密码」时） */
    suspend fun clearCredentials() {
        context.dataStore.edit {
            it.remove(KEY_ACCOUNT)
            it.remove(KEY_PASSWORD)
        }
    }
}
