package com.yh.schedule.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.yh.schedule.data.Repository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** JS 字符串转义 */
private fun String.jsEscape(): String =
    replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n")

/**
 * CAS 登录页地址（带 service，登录成功后回到教务 SSO）。
 * service 的 targetUrl = base64("http://jw.cdut.edu.cn/Logon.do?method=logonSSOcdlgdx")
 */
/**
 * 浏览器（隐藏 WebView）的起始地址。
 * 具体走教务 CAS 还是 VPN 的 CAS，由 [com.yh.schedule.core.WebConst.USE_VPN] 决定。
 */
private val CAS_LOGIN_URL: String
    get() = com.yh.schedule.core.WebConst.CAS_LOGIN_URL

/**
 * 登录页（**只有这一个原生界面，官网登录页不出现**）。
 *
 * 实现方式：CAS 登录页放在 1dp 的隐藏 WebView 里后台跑。
 * 1. 用户在本页输学号/密码 → 点「登录」
 * 2. 后台注入账密 + **自动点击页面「登录」按钮**
 * 3. 监听跳转判断结果：成功收 Cookie；失败把原因显示在本页
 * 4. 只有 CAS 强制要验证码时，才把后台页面展开让用户处理
 *
 * 必须在 WebView 里跑的原因：CAS 页有 `execution` token 与瑞数防护，
 * 密码要用页面脚本 `encrypt.encrypt(pwd)` 生成 `__RSA__`，纯 HTTP 提交必失败。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CasLoginScreen(
    repo: Repository,
    onSuccess: () -> Unit,
    onBack: () -> Unit,
    /**
     * 本地已有课表缓存时传入：登录超时不再把人扣在登录页，直接回落到上次同步的课表。
     * 为 null 表示没有可看的历史数据，只能留在登录页重试。
     */
    onUseCache: (() -> Unit)? = null,
) {
    var account by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var remember by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("正在准备登录环境…") }
    var error by remember { mutableStateOf<String?>(null) }
    var showWebView by remember { mutableStateOf(false) }   // 仅在需要验证码时展开
    var pageReady by remember { mutableStateOf(false) }
    var handled by remember { mutableStateOf(false) }
    // 已点过「登录」：超时把 busy 置 false 之后，WebView 仍可能稍后成功，
    // 用这个标记让成功判定不依赖 busy，避免"其实登上了但 App 不认"
    var loginSubmitted by remember { mutableStateOf(false) }
    var webRef by remember { mutableStateOf<WebView?>(null) }
    var retryCount = 0
    // 当前已登录的账号：只有用户输入的账号与它不同才清 Cookie（见 submit）
    var prevAccount by remember { mutableStateOf<String?>(null) }
    var cookiesClearedForSwitch by remember { mutableStateOf(false) }
    var pendingSwitchSubmit by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    // 自动填充上次保存的账号密码（对齐原版 saveInput）：用户可以直接点登录，
    // 换账号也只需在原值上改，不用从空开始敲
    LaunchedEffect(Unit) {
        prevAccount = repo.currentAccount()
        repo.savedCredentials()?.let { (a, p) ->
            if (account.isBlank()) account = a
            if (password.isBlank()) password = p
        }
    }

    // 兜底：CAS 页面有可能因为网络/跳转链变化一直不回调 onPageFinished，
    // 那登录按钮就会永远灰着、怎么点都没反应。8 秒后强制放开，让用户至少能试。
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(8000L)
        if (!pageReady) {
            pageReady = true
            if (!busy) status = "环境准备较慢，可直接点「登录」重试"
        }
    }

    // 展开后台页面（需要验证码）时收起键盘，避免遮挡
    LaunchedEffect(showWebView) {
        if (showWebView) keyboard?.hide()
    }

    // 登录超时保护。
    // 走 VPN 后链路变长（vpn.cdut.edu.cn → CAS → 回跳 VPN → 建会话），
    // 25 秒经常不够，放宽到 45 秒再判失败。
    LaunchedEffect(busy) {
        if (busy) {
            delay(45_000)
            if (busy) {
                busy = false
                status = "登录未完成"   // 同步重置，避免残留在"正在登录…"
                error = "登录超时，请检查网络后重试（若反复失败，可点到「服务」页重新登录）"
                // 已经点过「登录」仍被判超时，就别再把人扣在登录页：
                // 有上次同步的课表就先回到课表界面，登录可以之后再试。
                onUseCache?.invoke()
            }
        }
    }

    /** 提交后仍停在登录页 → 判断失败原因 */
    fun diagnose(view: WebView) {
        val js = """
            (function(){
              var t = document.body ? (document.body.innerText || '') : '';
              var all = document.querySelectorAll('#captcha');
              var capVisible = false;
              for (var i = 0; i < all.length; i++) {
                if (all[i].type !== 'hidden' && all[i].offsetParent !== null) capVisible = true;
              }
              if (capVisible) return 'CAPTCHA';
              // 「登录失败。」是 CDUT 新版 CAS 对账号/密码不匹配的实际文案，
              // 不认这句就会一直等到 45 秒超时，把"密码错"误报成"网络超时"
              if (t.indexOf('密码错误') >= 0 || t.indexOf('用户名或密码') >= 0
                  || t.indexOf('登录失败') >= 0) return 'BAD';
              if (t.indexOf('锁定') >= 0 || t.indexOf('冻结') >= 0) return 'LOCKED';
              if (t.indexOf('验证码') >= 0) return 'CAPTCHA';
              return 'WAIT';
            })()
        """.trimIndent()
        view.evaluateJavascript(js) { raw ->
            when (raw?.trim()?.trim('"')) {
                "CAPTCHA" -> {
                    busy = false
                    showWebView = true
                    status = "需要输入验证码，请在下方完成后会自动继续"
                }
                "BAD" -> {
                    busy = false
                    error = "账号或密码错误"
                    status = "请修改后重试"
                }
                "LOCKED" -> {
                    busy = false
                    error = "账号被锁定或冻结，请稍后重试"
                }
                else -> { /* 还在跳转 */ }
            }
        }
    }

    /** 注入账密并自动点「登录」 */
    fun submit(view: WebView) {
        busy = true
        loginSubmitted = true
        // 重新发起时清掉上一轮的红字
        error = null
        // 换账号才清旧会话：CAS 认旧 TGC 会直接跳回，新账号密码根本没机会输入。
        // 清完重载登录页，onPageFinished 检测到 pendingSwitchSubmit 自动再提交。
        // 同账号刷新不清 Cookie——会话得以保留，用户中途取消也不会把登录态搞坏，
        // 且 TGC 还有效时页面会直接自动跳回，一两秒就完成"刷新"。
        val last = prevAccount
        val switching = !cookiesClearedForSwitch &&
                !last.isNullOrBlank() &&
                !last.equals(account.trim(), ignoreCase = true)
        if (switching) {
            cookiesClearedForSwitch = true
            pendingSwitchSubmit = true
            status = "切换账号，正在清除旧会话…"
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
                view.loadUrl(CAS_LOGIN_URL)
            }
            return
        }
        status = "正在登录…"
        val js = """
            (function(){
              function setVal(id, v){
                // 新版 CAS 的真实字段是 hidden + Vue v-model（id=username/password），
                // 可见框只是 Element UI 的 el-input。以前这里跳过 hidden 元素，
                // 结果提交上去的是空账号空密码，页面只会回"登录失败。"。
                // hidden 字段同样要写值并派发 input，否则 v-model 不会更新。
                var els = document.querySelectorAll('#' + id);
                for (var i = 0; i < els.length; i++) {
                  var el = els[i];
                  el.value = v;
                  el.dispatchEvent(new Event('input',{bubbles:true}));
                  el.dispatchEvent(new Event('change',{bubbles:true}));
                }
              }
              setVal('username', '${account.jsEscape()}');
              setVal('password', '${password.jsEscape()}');
              setTimeout(function(){
                var btns = document.querySelectorAll('button, .el-button, input[type=button]');
                for (var i = 0; i < btns.length; i++) {
                  var t = ((btns[i].innerText || btns[i].value || '') + '').replace(/\s/g, '');
                  if (t.indexOf('登录') >= 0 && t.length <= 4) { btns[i].click(); return; }
                }
              }, 400);
              return 'submitted';
            })()
        """.trimIndent()
        view.evaluateJavascript(js, null)
        // CAS 是单页应用：登录失败时页面不刷新，onPageFinished 不会触发，
        // 因此主动轮询页面状态（成功跳转会被 onPageFinished 捕获并把 busy 置 false）
        scope.launch {
            repeat(12) {
                delay(2000)
                if (!busy) return@launch
                diagnose(view)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        // ---- 顶栏 ----
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text("登录", style = MaterialTheme.typography.titleMedium)
        }

        // ---- 原生登录表单（唯一可见界面）----
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (showWebView) Modifier else Modifier.weight(1f))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(24.dp))
            Text("掌上成理", fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(
                "成都理工大学 · 教务账号登录",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))

            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(0.4f),
                ),
            ) {
                Column(Modifier.padding(16.dp)) {
                    OutlinedTextField(
                        value = account,
                        onValueChange = { account = it; error = null },
                        label = { Text("学号") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; error = null },
                        label = { Text("密码") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = remember, onCheckedChange = { remember = it })
                        Text("记住账号密码", style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { webRef?.let { submit(it) } },
                        enabled = !busy && pageReady &&
                                account.isNotBlank() && password.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("登录中…")
                        } else {
                            Text("登录")
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            // 只显示一条：有错误就只显示错误，否则显示进度文案。
            // 之前 status 无条件渲染 + error 再渲染一行，会出现
            // "正在登录…" 和 "登录超时" 同时挂在界面上的矛盾状态。
            Text(
                text = error ?: status,
                style = MaterialTheme.typography.bodySmall,
                color = if (error != null) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary,
            )

            // 有缓存时的显式出口：不必等超时也能立刻回去看课表
            if (error != null && onUseCache != null) {
                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { onUseCache?.invoke() },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("先看上次同步的课表") }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "说明：登录由后台完成，官网页面不会打扰你。勾选「记住账号密码」后，" +
                        "账号密码会保存在本机（应用私有目录），下次自动填充。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
        }

        // ---- 后台 WebView：平时裁成 1dp（内部仍是正常尺寸，保证网络/渲染正常）；需要验证码时展开 ----
        Box(
            Modifier.then(
                if (showWebView) Modifier
                    .weight(1f)
                    .fillMaxWidth()
                else Modifier
                    .size(1.dp)
                    .clipToBounds()
            ),
        ) {
            AndroidView(
                // requiredSize 会忽略父容器约束，保证 WebView 内部按真实尺寸布局
                // （用 size() 会被父级 1dp 约束压扁，导致 Chromium 不做网络请求）
                modifier = if (showWebView) Modifier.fillMaxSize()
                else Modifier.requiredSize(360.dp, 640.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        // VPN 登录页 / 代理页会 http↔https 混用，默认策略会拦掉子资源
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        CookieManager.getInstance().setAcceptCookie(true)
                        // 关键：登录链是跨域的（vpn.cdut.edu.cn → cas.paas.cdut.edu.cn → 回跳），
                        // CAS 的 TGC 属于第三方 cookie。WebView 默认拒绝，
                        // 表现就是"认证过了但说没有可信凭证"。必须显式打开。
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webRef = this
                        // 接管 target="_blank" / window.open：
                        // 门户里的「教务管理系统」入口常是新窗口链接，WebView 默认不处理，
                        // 点了等于没点，表现为"停着不动 / 未取到会话凭据"
                        webChromeClient = object : android.webkit.WebChromeClient() {
                            override fun onCreateWindow(
                                view: WebView,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message,
                            ): Boolean {
                                val holder = WebView(view.context)
                                holder.webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        v: WebView,
                                        request: android.webkit.WebResourceRequest,
                                    ): Boolean {
                                        view.loadUrl(request.url.toString())
                                        return true
                                    }
                                }
                                (resultMsg.obj as WebView.WebViewTransport).webView = holder
                                resultMsg.sendToTarget()
                                return true
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                val u = url.orEmpty()
                                // 只记 host+path：SSO 跳转 URL 可能带 ticket，完整地址不应进日志
                                android.util.Log.i("CasLogin", "onPageFinished: ${u.substringBefore('?')}")
                                when {
                                    u.contains("cas.paas.cdut.edu.cn/cas/login") ||
                                            u.contains("cas-paas-cdut-edu-cn-s.vpn.cdut.edu.cn") ||
                                            u.contains("vpn.cdut.edu.cn/public/cas_login") -> {
                                        if (!pageReady) {
                                            pageReady = true
                                            if (!busy) status = "输入学号密码后点「登录」"
                                        }
                                        // 换账号清完 Cookie 重载后自动再提交一次，用户无感
                                        val wv = view
                                        if (wv != null && pendingSwitchSubmit) {
                                            pendingSwitchSubmit = false
                                            wv.postDelayed({ submit(wv) }, 600)
                                        } else if (busy) diagnose(view!!)
                                    }
                                    u.contains("sso/login") ||
                                            u.contains("Logon.do") ||
                                            u.contains("LoginToXk") -> {
                                        status = "正在建立教务会话…"
                                    }
                                    // 四种都算登录成功：
                                    // ① 智慧校园门户（VPN 登录后的落地页，最常见的成功标志）
                                    // ② VPN 门户 ③ 教务 VPN 代理域 ④ 教务内网直连（历史路径）
                                    u.contains("bsdt-cdut") ||
                                            u.contains("vpn.cdut.edu.cn/portal") ||
                                            u.contains(com.yh.schedule.core.WebConst.VPN_PROXY_HOST) ||
                                            u.contains("jw.cdut.edu.cn") -> {
                                        // 落到门户/教务域就说明会话有效。
                                        // 用户没任何操作也自动到了这里（同账号刷新、旧 TGC 仍有效）
                                        // 同样算成功——这正是「刷新登录」的秒过快速路径；
                                        // 只有当用户已把账号改成别的（想切换账号）才不自动关页面，
                                        // 否则会打断切换流程、永远登不上新账号。
                                        val last = prevAccount
                                        val editingSwitch = !last.isNullOrBlank() &&
                                                account.trim() != last.trim()
                                        if (!handled &&
                                            (busy || loginSubmitted || showWebView || !editingSwitch)
                                        ) {
                                            handled = true
                                            loginSubmitted = false
                                            busy = false
                                            status = "登录成功，正在保存…"
                                            scope.launch {
                                                delay(2000)
                                                val cm = CookieManager.getInstance()
                                                val casCookie = cm.getCookie("https://cas.paas.cdut.edu.cn")
                                                val jwCookie = cm.getCookie("https://jw.cdut.edu.cn")
                                                // VPN 模式下会话 cookie 落在 vpn.cdut.edu.cn 和门户域上，
                                                // 之前只读 cas / jw 两个域，导致"其实登上了"被判成
                                                // "未取到会话凭据"——这是 VPN 链路一直失败的真正原因之一。
                                                val vpnCookie = cm.getCookie("https://vpn.cdut.edu.cn")
                                                val portalCookie = cm.getCookie(
                                                    com.yh.schedule.core.WebConst.PORTAL_URL
                                                )
                                                // VPN 链路里真正决定教务能不能进的是代理域上的会话：
                                                // CAS 的 TGC 落在 cas-paas-...，教务 jw 的 JSESSIONID 落在 jw-cdut-...。
                                                // 之前只读直连 cas/jw，代理域为空判断会把已登录当成没登录。
                                                val casProxyCookie = cm.getCookie(
                                                    "https://cas-paas-cdut-edu-cn-s.vpn.cdut.edu.cn:8118"
                                                )
                                                val jwProxyCookie = cm.getCookie(
                                                    "http://jw-cdut-edu-cn-s.vpn.cdut.edu.cn:8118"
                                                )

                                                val directMerged = listOfNotNull(casCookie, jwCookie)
                                                    .joinToString("; ")
                                                val merged = if (com.yh.schedule.core.WebConst.USE_VPN) {
                                                    listOfNotNull(
                                                        directMerged.takeIf { it.isNotBlank() },
                                                        vpnCookie,
                                                        portalCookie,
                                                        casProxyCookie,
                                                        jwProxyCookie,
                                                    ).joinToString("; ")
                                                } else {
                                                    directMerged
                                                }

                                                if (merged.isNotBlank()) {
                                                    repo.onWebLoginSuccess(
                                                        merged,
                                                        account = account,
                                                        password = password,
                                                        remember = remember,
                                                    )
                                                    onSuccess()
                                                } else {
                                                    handled = false
                                                    busy = false
                                                    error = "未取到会话凭据：cas/jw" +
                                                            (if (com.yh.schedule.core.WebConst.USE_VPN) "/vpn/门户" else "") +
                                                            " 四个域的 cookie 均为空，请重试"
                                                }
                                            }
                                        } else if (!handled && editingSwitch) {
                                            // 旧会话自动放行、但用户已改账号：不关页面，
                                            // 放开按钮让他点「登录」走切换流程（清 Cookie→重载→自动提交）
                                            pageReady = true
                                            status = "旧会话仍有效，点「登录」即可切换到新账号"
                                        }
                                    }
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                // 只处理主文档失败；DNS 抖动很常见，重试几次（对齐抓取器的重试策略）
                                if (request?.isForMainFrame != true) return
                                android.util.Log.w(
                                    "CasLogin",
                                    "onReceivedError: ${request?.url} ${error?.description}",
                                )
                                // 只重试 2 次：VPN 的 ticket 是一次性的，
                                // 反复重新加载会把 ticket 消费掉，越重试越拿不到凭据
                                if (retryCount < 2) {
                                    retryCount++
                                    status = "网络不稳定，正在重试（$retryCount/2）…"
                                    view?.postDelayed({
                                        view.loadUrl(CAS_LOGIN_URL)
                                    }, 1500)
                                } else {
                                    busy = false
                                    // 重试耗尽也要放开按钮，否则页面停在「正在准备登录环境…」
                                    // 且「登录」永远是灰的，用户完全无法操作
                                    pageReady = true
                                    status = "网络异常：${error?.description ?: "加载失败"}，请返回重试"
                                }
                            }
                        }
                        loadUrl(CAS_LOGIN_URL)
                    }
                },
            )
        }
    }
}

/**
 * D4「自动刷新登录」：冷启动后在后台用已保存的账密重新走一次 CAS。
 *
 * 与 [CasLoginScreen] 同源：1dp 隐藏 WebView 打开 CAS 页 → 注入账密并点登录
 * → 命中 VPN 门户 / 代理教务域就算成功。全程无界面，不打扰用户；
 * 失败静默返回，由调用方最多提示一次。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AutoLoginRefresher(
    account: String,
    password: String,
    onDone: (Boolean) -> Unit,
) {
    AndroidView(
        modifier = Modifier.size(1.dp),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mixedContentMode =
                    android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                var submitted = 0
                var done = false
                fun finish(ok: Boolean) {
                    if (done) return
                    done = true
                    android.util.Log.i("AutoLogin", "done=$ok")
                    onDone(ok)
                }
                fun submit(view: WebView) {
                    if (done) return
                    val js = """
                        (function(){
                          function setVal(id, v){
                            // 同 CasLoginScreen.submit：真实字段是 hidden + v-model，不能跳过
                            var els = document.querySelectorAll('#' + id);
                            for (var i = 0; i < els.length; i++) {
                              var el = els[i];
                              el.value = v;
                              el.dispatchEvent(new Event('input',{bubbles:true}));
                              el.dispatchEvent(new Event('change',{bubbles:true}));
                            }
                          }
                          setVal('username', '${account.jsEscape()}');
                          setVal('password', '${password.jsEscape()}');
                          setTimeout(function(){
                            var btns = document.querySelectorAll('button, .el-button, input[type=button]');
                            for (var i = 0; i < btns.length; i++) {
                              var t = ((btns[i].innerText || btns[i].value || '') + '').replace(/\s/g, '');
                              if (t.indexOf('登录') >= 0 && t.length <= 4) { btns[i].click(); return; }
                            }
                          }, 400);
                          return 'submitted';
                        })()
                    """.trimIndent()
                    view.evaluateJavascript(js, null)
                }

                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (view == null || done) return
                        val u = url.orEmpty()
                        android.util.Log.i("AutoLogin", "onPageFinished: $u")
                        when {
                            // CAS 登录页：最多提交两次，仍回到登录页就放弃（密码变更/验证码）
                            u.contains("cas.paas.cdut.edu.cn/cas/login") ||
                                    u.contains("cas-paas-cdut-edu-cn-s.vpn.cdut.edu.cn") ||
                                    u.contains("vpn.cdut.edu.cn/public/cas_login") -> {
                                if (submitted < 2) {
                                    submitted++
                                    view.postDelayed({ submit(view) }, 600)
                                } else {
                                    finish(false)
                                }
                            }
                            u.contains("bsdt-cdut") ||
                                    u.contains("vpn.cdut.edu.cn/portal") ||
                                    u.contains(com.yh.schedule.core.WebConst.VPN_PROXY_HOST) ||
                                    u.contains("jw.cdut.edu.cn") -> {
                                // 留一点时间让 Set-Cookie 落盘再判定成功
                                view.postDelayed({ finish(true) }, 1200)
                            }
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            android.util.Log.w("AutoLogin", "error: ${error?.description}")
                        }
                    }
                }
                loadUrl(CAS_LOGIN_URL)
                // 超时兜底：VPN 链路比直连长，给 45 秒
                postDelayed({ finish(false) }, 45_000)
            }
        },
    )
}
