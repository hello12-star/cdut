-- ============================================================
-- 掌上成理 · 云同步服务端 schema（SQLite 3.35+）
-- 文件用途：
--   1) server/src/main/resources/db/schema.sql（Spring SQL 初始化，mode=always）
--   2) docs/cloud-sync/schema.sql（设计与审阅用，内容保持一致）
--
-- 约定：
--   - 日期用 TEXT ISO-8601（yyyy-MM-dd），时间用 TEXT（HH:mm）
--   - 布尔用 INTEGER 0/1，并加 CHECK
--   - 客户端时间戳用 INTEGER（Unix ms）；服务端时间用 TEXT UTC ISO-8601
--   - 所有用户数据表以 user_id 做外键，删除用户级联删除
--   - 本文件是 v1 幂等建表脚本；后续改表必须手写迁移并在 README 记录
-- ============================================================

PRAGMA foreign_keys = ON;

-- ------------------------------------------------------------
-- 用户与认证
-- ------------------------------------------------------------

CREATE TABLE IF NOT EXISTS users (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    student_id    TEXT    NOT NULL UNIQUE,
    password_hash TEXT    NOT NULL,              -- BCrypt，绝不存明文
    nickname      TEXT    NOT NULL DEFAULT '',
    created_at    TEXT    NOT NULL,
    updated_at    TEXT    NOT NULL,
    CHECK (length(student_id) BETWEEN 6 AND 20)
);

-- 刷新令牌：只存 SHA-256 哈希，明文只在签发时返回一次
CREATE TABLE IF NOT EXISTS refresh_tokens (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id    INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash TEXT    NOT NULL UNIQUE,
    expires_at TEXT    NOT NULL,
    revoked_at TEXT,                              -- NULL = 未撤销
    created_at TEXT    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_refresh_tokens_user
    ON refresh_tokens(user_id);

-- 设备表：用于展示「上次从哪台设备同步」，不做设备级鉴权
CREATE TABLE IF NOT EXISTS devices (
    id           TEXT    PRIMARY KEY,             -- 客户端生成的 UUID
    user_id      INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name         TEXT    NOT NULL DEFAULT '',
    last_seen_at TEXT    NOT NULL,
    created_at   TEXT    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_devices_user
    ON devices(user_id);

-- 同步版本：每个用户一行，PUT 成功一次 +1
CREATE TABLE IF NOT EXISTS sync_state (
    user_id    INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    version    INTEGER NOT NULL DEFAULT 0 CHECK (version >= 0),
    updated_at TEXT    NOT NULL
);

-- ------------------------------------------------------------
-- 业务快照
-- ------------------------------------------------------------

-- 课表：整包替换（先 DELETE 再 INSERT），不做单条增量
CREATE TABLE IF NOT EXISTS courses (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id       INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name          TEXT    NOT NULL,
    room          TEXT    NOT NULL DEFAULT '',
    teacher       TEXT    NOT NULL DEFAULT '',
    day_of_week   INTEGER NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    start_section INTEGER NOT NULL CHECK (start_section BETWEEN 1 AND 12),
    section_count INTEGER NOT NULL CHECK (section_count BETWEEN 1 AND 12),
    start_week    INTEGER NOT NULL CHECK (start_week >= 0),
    end_week      INTEGER NOT NULL CHECK (end_week >= 0),
    week_parity   INTEGER NOT NULL DEFAULT 0 CHECK (week_parity IN (0, 1, 2)),
    start_time    TEXT    NOT NULL,                -- HH:mm
    end_time      TEXT    NOT NULL,                -- HH:mm
    weeks_json    TEXT    NOT NULL DEFAULT '[]',   -- 展开后的周次数组
    sort_order    INTEGER NOT NULL DEFAULT 0
);

-- 周视图：按用户 + 星期取课程
CREATE INDEX IF NOT EXISTS idx_courses_user_day
    ON courses(user_id, day_of_week);

-- 自定义日程：sync_id 由客户端生成（UUID 去掉横线），跨设备稳定
CREATE TABLE IF NOT EXISTS custom_events (
    user_id          INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    sync_id          TEXT    NOT NULL,
    title            TEXT    NOT NULL,
    date             TEXT    NOT NULL,             -- yyyy-MM-dd
    end_date         TEXT    NOT NULL DEFAULT '',
    start_time       TEXT    NOT NULL DEFAULT '08:00',
    end_time         TEXT    NOT NULL DEFAULT '09:00',
    note             TEXT    NOT NULL DEFAULT '',
    type             TEXT    NOT NULL DEFAULT 'SCHEDULE' CHECK (type IN ('SCHEDULE', 'DEADLINE')),
    remark           TEXT    NOT NULL DEFAULT '',
    updated_at       INTEGER NOT NULL DEFAULT 0,   -- 客户端 Unix ms
    deleted          INTEGER NOT NULL DEFAULT 0 CHECK (deleted IN (0, 1)),
    client_device_id TEXT    NOT NULL DEFAULT '',
    PRIMARY KEY (user_id, sync_id)
);

-- 聚焦页 / 周视图：按用户 + 日期范围取未删除日程
CREATE INDEX IF NOT EXISTS idx_events_user_deleted_date
    ON custom_events(user_id, deleted, date);

-- 考试：整包替换
CREATE TABLE IF NOT EXISTS exams (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id   INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    course    TEXT    NOT NULL,
    exam_date TEXT    NOT NULL,
    time_range TEXT   NOT NULL DEFAULT '',
    room      TEXT    NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_exams_user_date
    ON exams(user_id, exam_date);

-- 偏好：每个用户一行，整包替换（最后同步的设备生效）
CREATE TABLE IF NOT EXISTS user_prefs (
    user_id            INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    theme_mode         TEXT    NOT NULL DEFAULT 'system',
    show_weekend       INTEGER NOT NULL DEFAULT 0 CHECK (show_weekend IN (0, 1)),
    show_overdue       INTEGER NOT NULL DEFAULT 0 CHECK (show_overdue IN (0, 1)),
    webview_dark       INTEGER NOT NULL DEFAULT 0 CHECK (webview_dark IN (0, 1)),
    query_order        TEXT    NOT NULL DEFAULT '',
    course_alpha       REAL    NOT NULL DEFAULT 1.0,
    course_text_scale  REAL    NOT NULL DEFAULT 1.0,
    course_line_scale  REAL    NOT NULL DEFAULT 1.0,
    infinite_wheel     INTEGER NOT NULL DEFAULT 1 CHECK (infinite_wheel IN (0, 1)),
    auto_refresh_login INTEGER NOT NULL DEFAULT 0 CHECK (auto_refresh_login IN (0, 1)),
    colorful_courses   INTEGER NOT NULL DEFAULT 1 CHECK (colorful_courses IN (0, 1)),
    term_start_monday  TEXT,                       -- yyyy-MM-dd，可空
    reminder_enabled   INTEGER NOT NULL DEFAULT 0 CHECK (reminder_enabled IN (0, 1)),
    reminder_hour      INTEGER NOT NULL DEFAULT 22 CHECK (reminder_hour BETWEEN 0 AND 23),
    reminder_minute    INTEGER NOT NULL DEFAULT 0 CHECK (reminder_minute BETWEEN 0 AND 59),
    updated_at         TEXT    NOT NULL
);

-- 同步日志：排查「哪台设备、哪次、传了多少条」
CREATE TABLE IF NOT EXISTS sync_log (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id     INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id   TEXT    NOT NULL DEFAULT '',
    version     INTEGER NOT NULL,
    courses     INTEGER NOT NULL DEFAULT 0,
    events      INTEGER NOT NULL DEFAULT 0,
    exams       INTEGER NOT NULL DEFAULT 0,
    created_at  TEXT    NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_sync_log_user_created
    ON sync_log(user_id, created_at);

-- ============================================================
-- 索引验证（开发时手动执行，配合 EXPLAIN QUERY PLAN）
-- ============================================================
--
-- 1) 周视图取某天课程：应命中 idx_courses_user_day
-- EXPLAIN QUERY PLAN
-- SELECT name, start_time, end_time, room
-- FROM courses
-- WHERE user_id = 1 AND day_of_week = 3
-- ORDER BY start_time;
--
-- 2) 聚焦页取一周日程：应命中 idx_events_user_deleted_date
-- EXPLAIN QUERY PLAN
-- SELECT title, date, start_time, end_time
-- FROM custom_events
-- WHERE user_id = 1 AND deleted = 0
--   AND date BETWEEN '2026-11-23' AND '2026-11-29'
-- ORDER BY date, start_time;
--
-- 3) 考试倒计时：应命中 idx_exams_user_date
-- EXPLAIN QUERY PLAN
-- SELECT course, exam_date, time_range, room
-- FROM exams
-- WHERE user_id = 1 AND exam_date >= '2026-11-23'
-- ORDER BY exam_date;
--
-- 4) 令牌校验：token_hash 上的 UNIQUE 索引自动生效
-- EXPLAIN QUERY PLAN
-- SELECT user_id, expires_at, revoked_at
-- FROM refresh_tokens
-- WHERE token_hash = '...';
--
-- 5) 对照实验：去掉 idx_events_user_deleted_date 后重跑第 2 条，
--    应看到 SCAN custom_events（全表扫描），原因是没有可用索引前缀。
--
-- 常用排障：
-- SELECT * FROM sync_log ORDER BY id DESC LIMIT 20;
-- SELECT user_id, version, updated_at FROM sync_state;
-- PRAGMA index_list('custom_events');
