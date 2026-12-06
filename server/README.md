# 掌上成理云同步服务

独立于 Android Gradle 工程的 Spring Boot 3.4.5 服务，使用 Java 21、Spring JDBC、SQLite 和 JWT，提供独立云账号及整包快照同步。教务数据仍由 Android WebView 获取，服务端不代登录教务，不接收教务密码、CAS Cookie 或 WebVPN 凭据。

协议与字段说明见 [云同步规格](../docs/cloud-sync/spec.md)，本轮执行结果及未验收项见 [验收记录](../docs/cloud-sync/验收记录.md)。本文按当前实现描述，不代表所有规格条目均已通过实机验收。

## 1. 本机启动（Windows PowerShell）

要求 JDK 21，首次运行需要联网下载 Maven 与依赖。仓库附带 Maven Wrapper，固定使用 Maven 3.9.9，无需另装 Maven。

```powershell
$env:JAVA_HOME = 'D:\workbuddy_workplace\cdut-helper\jdk21\jdk-21.0.2'
$env:PATH = "$env:JAVA_HOME\bin;" + $env:PATH
Set-Location 'D:\workbuddy_workplace\cdut-helper\server'
java -version

$secretBytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($secretBytes)
$rng.Dispose()
$env:JWT_SECRET = [Convert]::ToBase64String($secretBytes)
$env:CDUT_REGISTER_INVITE_CODE = 'local-development-invite'
$env:SERVER_ADDRESS = '127.0.0.1'

.\mvnw.cmd spring-boot:run
```

上面的密钥生成与邀请码仅用于本地临时联调；生产密钥应安全生成、妥善保存并在重启时继续注入，不要提交到仓库。更换 JWT 密钥会使原有 access token 失效。环境变量只作用于当前 PowerShell 及其子进程。

另开终端检查健康状态：

```powershell
curl.exe http://localhost:8080/api/v1/health
```

预期 HTTP 200，JSON 的 `status`、`db` 均为 `ok`，另有 UTC `time`。前台运行结束时用 Ctrl+C 停止服务。

- 必须从 `server` 目录启动，默认数据库路径相对于当前工作目录。
- 入口自动创建 `./data`，默认使用 `./data/cdut.db`，通过 `src/main/resources/db/schema.sql` 幂等建表。已有数据库不会因启动被清空；`CREATE TABLE IF NOT EXISTS` 不是已有表结构迁移方案。
- SQLite 使用 WAL、5 秒 busy timeout、外键约束，Hikari 连接池大小为 1；只按单机单实例使用。
- 若自定义数据库路径，先自行创建其父目录；入口只负责创建当前目录下的 `data`。
- 不要为重试测试、忘记密码或解决启动问题删除已有数据库。备份运行中的 WAL 数据库应使用 SQLite 备份机制，不能仅复制主 `.db` 文件便视为完整备份。

### Android 联调

- 模拟器服务器地址为 `http://10.0.2.2:8080`，客户端自动拼接 `/api/v1`；不要重复填写 API 前缀。
- 上面启动示例仅监听本机。真机通过局域网联调需要将 `SERVER_ADDRESS` 改为 `0.0.0.0` 后重启，并按需放行防火墙；debug 源集已允许局域网 HTTP，可填写电脑实际 IP 与端口，仅在可信测试网络使用。main/release 配置未放宽。
- 云账号密码应独立设置，不要使用教务密码。新设备可从登录页“云账号登录/恢复”进入云同步，恢复课表后返回主界面离线查看，无需登录教务；手动同步在本机教务账号非空且与云学号不同的情况下仍会拒绝。代码已修复，双设备与真实日历写入仍待设备验收，详见验收记录。
- release 对任意云服务地址默认要求 HTTPS，默认模拟器 HTTP 地址不可直接沿用；现有 release/main 配置仍保留 `vpn.cdut.edu.cn`、`jw.cdut.edu.cn` 的教务明文例外，不是全面禁止 HTTP。服务器地址现在严格仅 debug 可编辑，release 联调/发布仍需另行准备正确的 HTTPS 默认地址。

## 2. 环境变量

| 变量 | 默认值 | 用途与注意事项 |
|---|---|---|
| `JAVA_HOME` / `PATH` | 系统环境 | 构建及启动使用 JDK 21；Android 精简 wrapper 直接调用 `PATH` 中的 `java`，两者都要设置 |
| `JWT_SECRET` | `dev-only-secret-change-me-32-chars!!` | 至少 32 字符；生产必须自行注入高熵随机密钥。当前实现对默认密钥只打印警告，并未按 profile 强制禁止生产启动 |
| `JWT_ACCESS_TTL` | `900` | access token 有效期，秒 |
| `JWT_REFRESH_TTL_DAYS` | `30` | refresh token 有效期，天 |
| `CDUT_REGISTER_INVITE_CODE` | 空 | 空值关闭注册，返回 `403 REGISTER_DISABLED`；非空时注册必须提交匹配邀请码 |
| `CDUT_DB_URL` | `jdbc:sqlite:./data/cdut.db?journal_mode=WAL&busy_timeout=5000&foreign_keys=on` | SQLite JDBC URL；联调建议单独指定测试库，不使用真实用户数据库 |
| `SERVER_PORT` | `8080` | Spring Boot 标准端口覆盖 |
| `SERVER_ADDRESS` | `0.0.0.0` | Spring Boot 标准监听地址覆盖；本机测试可收窄为 `127.0.0.1` |
| `SPRING_PROFILES_ACTIVE` | 未设置 | 可选 `dev`，将服务端包日志级别调整为 DEBUG；不会自动开启注册，也不会改变 JWT 安全要求 |

邀请码的实际变量名是 **`CDUT_REGISTER_INVITE_CODE`**，不是规格部分文字中的 `REGISTER_INVITE_CODE`。未配置邀请码只关闭新注册，不等于关闭既有账号登录。

## 3. API 一览

统一前缀 `/api/v1`，请求与响应为 UTF-8 JSON。需要认证的接口使用 `Authorization: Bearer <accessToken>`。服务端时间为 ISO-8601 UTC；日程 `updatedAt` 为毫秒时间戳。

| 方法与路径 | 认证 | 请求 | 成功响应 |
|---|---|---|---|
| `GET /api/v1/health` | 无 | 无 | `200`：`status`、`db`、`time` |
| `POST /api/v1/auth/register` | 邀请码，无 Bearer | `studentId`、`password`、可选 `nickname`、`inviteCode` | `201`：`{user, token}` |
| `POST /api/v1/auth/login` | 无 | `studentId`、`password` | `200`：`{user, token}` |
| `POST /api/v1/auth/refresh` | 无 Bearer | `refreshToken` | `200`：`{user, token}`，旧 refresh token 立即撤销 |
| `POST /api/v1/auth/logout` | Bearer | `refreshToken` | `204`，撤销当前用户对应 refresh token，重复调用仍为 `204` |
| `GET /api/v1/sync` | Bearer | 无 | `200`：`{version, updatedAt, serverTime, payload}` |
| `PUT /api/v1/sync` | Bearer | `baseVersion`、`deviceId`、`deviceName`、`jwAccount`、`payload` | `200`：`{version, updatedAt}` |

### 账号与令牌

- 注册学号为 6–20 位数字，云密码为 8–64 字符，昵称最多 20 字符。
- `user` 包含 `id`、`studentId`、`nickname`；`token` 包含 `accessToken`、`refreshToken`、`tokenType`（`Bearer`）、`expiresIn`（秒）。
- 当前刷新接口与注册/登录一样返回 `{user, token}`，不是裸 token 对象。
- 密码使用 BCrypt；refresh token 为 32 字节随机数的 Base64URL 表达，数据库只存 SHA-256 哈希。
- access token 为签名 JWT，不是加密数据；不要将任何令牌或密码写入日志、截图或提交仓库。
- 登出撤销所提交的 refresh token，并不立即吊销已发出的 access token；access token 到期后失效。

### 快照与冲突

`payload` 包含 `termStartMonday`、`courses`、`events`、`exams`、`prefs`，完整字段见规格 4.3。课程最多 500 条、日程最多 2000 条、考试最多 200 条；日期为 `yyyy-MM-dd`，课程/日程时间为 `HH:mm`。

- 新账号 `GET` 返回 `version=0`、空集合及默认偏好。
- `PUT` 的 `jwAccount` 必须与 JWT 学号一致，否则 `403 JW_ACCOUNT_MISMATCH`。
- `baseVersion` 必须等于服务端当前版本；成功后版本加 1。相同旧版本的请求重发会冲突，不是幂等覆盖。
- 这是整包替换，不是增量合并；上传空集合会清空该账号对应云端集合。不要用真实账号尝试空快照或覆盖测试。
- `409 SYNC_VERSION_CONFLICT` 的 `details` 包含最新 `version` 和 `payload`。客户端供用户选择从云端恢复、用本机覆盖或取消；不要在没有用户确认时盲目重试覆盖。
- 服务端在事务内更新版本、替换数据、记录同步日志及设备信息。日程由跨设备 `syncId` 标识，可携带 `deleted` 墓碑。
- 同一账号同一 `deviceId` 在 60 秒内推送超过 10 次，超出的请求返回 `429 RATE_LIMITED` 且不写库；被限流的请求不计入次数。计数保存在服务端进程内存，重启后清零，多实例部署不共享。`deviceId` 由客户端提供，轮换 `deviceId` 可绕过该限制。

### 错误响应

通用结构为 `{code, message, details}`；无附加信息时 `details` 为 `null`，冲突和字段校验等错误会附加详情。服务器内部错误返回通用信息和 `traceId`，不向客户端返回堆栈。

| HTTP | 主要 code |
|---|---|
| `400` | `VALIDATION_ERROR` |
| `401` | `INVALID_CREDENTIALS`、`INVALID_TOKEN`、`TOKEN_EXPIRED`、`INVALID_REFRESH_TOKEN` |
| `403` | `REGISTER_DISABLED`、`INVALID_INVITE_CODE`、`JW_ACCOUNT_MISMATCH` |
| `404` | `NOT_FOUND` |
| `409` | `ACCOUNT_EXISTS`、`SYNC_VERSION_CONFLICT` |
| `429` | `RATE_LIMITED` |
| `413` | `PAYLOAD_TOO_LARGE` |
| `500` | `INTERNAL_ERROR` |

非公开 `/api/` 路径先经过认证，因此未带令牌请求未知 API 也可能先收到 `401`。请求大小过滤器对 `PUT /api/v1/sync` 中声明 `Content-Length` 超过 2 MiB 的请求返回 `413`；当前没有对未知长度/chunked 请求做等价的流式上限校验，不能将其作为生产环境完整的请求体大小防护。

## 4. 测试与打包

以下是可复用命令；本轮实际执行了哪些命令，以验收记录为准。

```powershell
# 当前目录为 server，已设置 JDK 21
.\mvnw.cmd test
.\mvnw.cmd package
java -jar .\target\cdut-server-0.1.0.jar
```

测试报告在 `target/surefire-reports/`。打包与运行同样需要上述运行环境变量；`package` 和运行示例不是本轮已执行结果。

Android 收尾命令在项目根目录执行，仍须同时设置 JDK 21 的 `JAVA_HOME` 与 `PATH`，不要加 `--offline`（MockWebServer 4.12.0 等依赖可能需要下载）：

```powershell
Set-Location 'D:\workbuddy_workplace\cdut-helper'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

## 5. 已知限制与发布前事项

- 不做服务端抓教务、不上传教务凭据；同步的是解析后的课程、日程、考试列表及指定偏好，不包含成绩、考试详情页、查询中心页面内容。
- 仅当前学期快照，无多学期管理、字段级合并、协同编辑、实时推送或后台周期同步。
- 首版无找回密码、邮箱验证；不要通过删除整个数据库处理单个账号问题。
- SQLite 单实例；公网部署、反向代理 HTTPS、生产密钥管理、接口限流及上架应用商店不在本轮验证范围。
- 默认 JWT 密钥在所有 profile 下都只是告警；部署前必须主动配置安全密钥。异常日志及 HTTP 安全边界仍需要专项实测，不能仅凭单测判定安全验收完成。
- Android Room v3→v4 覆盖安装、系统日历权限与事件写入、双设备七步同步尚需手工验证；详见验收记录。
