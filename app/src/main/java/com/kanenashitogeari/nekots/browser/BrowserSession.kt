package com.kanenashitogeari.nekots.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kanenashitogeari.nekots.app
import com.kanenashitogeari.nekots.data.LenientJson
import com.kanenashitogeari.nekots.data.Site
import com.kanenashitogeari.nekots.data.hostOf
import com.kanenashitogeari.nekots.translate.Bubble
import com.kanenashitogeari.nekots.translate.StoryContext
import com.kanenashitogeari.nekots.translate.Strip
import com.kanenashitogeari.nekots.translate.stitch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID

/** 화면 아래에 잠깐 띄울 알림. needsKey면 "설정으로" 버튼을 함께 보여 준다. */
data class Notice(val message: String, val needsKey: Boolean = false)

// 한꺼번에 메모리에 올려 처리하는 그림 수. 긴 웹툰 한 장이 수십 MB라 너무 많이 올리지 않는다.
private const val CONCURRENT_IMAGES = 5
// 이웃 그림을 이어 볼 때 같은 그림을 두 번 내려받지 않도록 잠깐 들고 있는 그림 수
private const val KEPT_IMAGES = 6
// order(세로 위치) 하나에 조각 번호를 붙일 자리
private const val ORDER_STEP = 1000L

/**
 * 브라우저 화면 하나의 WebView와 번역 상태.
 * 화면(Compose)은 여기의 상태를 읽어 그리기만 하고, 페이지와 주고받는 일은 전부 여기서 한다.
 * scope는 메인 스레드에서 도는 화면 수명의 스코프여야 한다.
 */
@SuppressLint("SetJavaScriptEnabled")
class BrowserSession(context: Context, private val scope: CoroutineScope, private val site: Site?) {
    private val app = context.app

    var title by mutableStateOf("")
        private set
    var url by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(0)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var translating by mutableStateOf(false)
        private set

    /** 지금 번역 중인 그림 수 */
    var working by mutableIntStateOf(0)
        private set
    val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 8)

    // 페이지를 새로 열 때마다 바뀐다. 이 값을 아는 스크립트(우리가 넣은 neko.js)의 요청만 받는다.
    private var token = ""
    private val jobs = HashMap<Int, Job>()
    private val imageSlots = Semaphore(CONCURRENT_IMAGES)
    private val story = StoryContext()
    private var storyHost = ""
    // 최근에 받은 그림(주소 → 그림). 가장 오래 안 쓴 것부터 버린다.
    private val keptImages = LinkedHashMap<String, Bitmap>(8, 0.75f, true)
    private val loadingImages = HashMap<String, Deferred<Bitmap?>>()
    // "다시 번역"을 누른 페이지에서는 저장해 둔 결과를 쓰지 않는다
    private var skipCache = false
    // 같은 오류(키가 틀림 등)가 그림마다 반복되므로 알림은 페이지당 한 번만
    private var errorNoticed = false
    private var iconSaved = false
    private val script: String by lazy { context.assets.open("neko.js").bufferedReader().use { it.readText() } }

    val webView: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // https 페이지가 http 그림을 쓰는 오래된 만화 사이트가 있다
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            // 새 창은 열지 않는다 — 만화 사이트의 새 창은 거의 광고 팝업이다
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

        addJavascriptInterface(
            PageBridge(
                onRequest = { token, id, order, src, pageUrl, prevSrc, nextSrc ->
                    startJob(token, id, order) {
                        val own = imageAt(src, pageUrl)
                        if (own == null) {
                            // 앱이 못 받으면(차단 등) 페이지에 픽셀을 꺼내 달라고 한다 → onData로 다시 들어온다
                            js("__neko.exportImage($id)")
                            null
                        } else {
                            val previous = prevSrc.takeIf { it.isNotEmpty() }?.let { imageAt(it, pageUrl) }
                            val next = nextSrc.takeIf { it.isNotEmpty() }?.let { imageAt(it, pageUrl) }
                            val strip = withContext(Dispatchers.Default) { stitch(own, previous, next) }
                            // 이웃을 붙여 본 결과는 혼자 본 결과와 다르므로 저장할 때도 구분한다
                            val joined = (if (strip.ownTop > 0) "+위" else "") +
                                (if (strip.image.height > strip.ownTop + strip.ownHeight) "+아래" else "")
                            strip to src + joined
                        }
                    }
                },
                onData = { token, id, order, dataUrl ->
                    startJob(token, id, order) {
                        decodeDataUrl(dataUrl)?.let { Strip(it, 0, it.height) to "data:" + sha256(dataUrl) }
                            ?: throw IllegalStateException("이 그림은 읽을 수 없어요.")
                    }
                },
                onExportFailed = { token, id ->
                    scope.launch { if (token == this@BrowserSession.token) fail(id, "이 사이트의 그림은 읽을 수 없게 막혀 있어요.") }
                },
            ),
            "NekoBridge",
        )

        // 이 블록 안에서 url·title·progress는 WebView의 것(읽기 전용)이라, 우리 상태는 this@BrowserSession으로 가리킨다
        webViewClient = object : WebViewClient() {
            // 앱 실행(intent://, market://) 같은 주소는 따라가지 않는다 — 광고가 다른 앱을 여는 걸 막는다
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme !in setOf("http", "https")

            override fun onPageStarted(view: WebView, pageUrl: String, favicon: Bitmap?) {
                token = UUID.randomUUID().toString()
                cancelJobs()
                // 같은 사이트 안에서 다음 화로 넘어가면 앞 화의 끝 대사가 문맥으로 이어진다. 다른 사이트면 버린다.
                if (hostOf(pageUrl) == storyHost) story.startNewPage() else story.clear()
                storyHost = hostOf(pageUrl)
                keptImages.clear()
                skipCache = false
                errorNoticed = false
                this@BrowserSession.url = pageUrl
            }

            // 광고 스크립트가 느린 사이트는 onPageFinished가 한참 늦다. 그림이 보이기 시작할 때 먼저 넣는다.
            override fun onPageCommitVisible(view: WebView, pageUrl: String) = inject()
            override fun onPageFinished(view: WebView, pageUrl: String) {
                inject()
                rememberPage()
            }

            override fun doUpdateVisitedHistory(view: WebView, pageUrl: String, isReload: Boolean) {
                this@BrowserSession.url = pageUrl
                canGoBack = view.canGoBack()
                // 주소만 바뀌고 새로 읽지 않는 사이트(화면 전환을 스크립트로 하는 곳)도 여기는 지난다
                rememberPage()
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                this@BrowserSession.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView, pageTitle: String?) {
                this@BrowserSession.title = pageTitle.orEmpty()
                rememberPage()
            }

            // 등록한 사이트를 처음 열 때 그 사이트의 아이콘을 받아 홈 목록에 쓴다
            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                val current = view.url ?: return
                if (site == null || icon == null || iconSaved || hostOf(current) != hostOf(site.url)) return
                iconSaved = true
                scope.launch { app.sites.saveIcon(site.id, icon) }
            }
        }
    }

    fun load(address: String) = webView.loadUrl(address)

    /** 번역을 켜거나 끈다. 켜려는데 모델·키가 없으면 켜지 않고 알린다. */
    fun setTranslating(on: Boolean, quiet: Boolean = false) {
        scope.launch {
            if (on && app.settings.current().activeConfig() == null) {
                if (!quiet) notices.emit(Notice("번역하려면 먼저 API 키를 등록해 주세요.", needsKey = true))
                return@launch
            }
            translating = on
            if (!on) cancelJobs()
            js("window.__neko&&__neko.setEnabled($on)")
        }
    }

    /** 설정의 "사이트를 열면 바로 번역"이 켜져 있으면 조용히 켠다(키가 없으면 아무 일도 없다). */
    fun startTranslatingIfAuto() {
        scope.launch { if (app.settings.current().autoTranslate) setTranslating(true, quiet = true) }
    }

    /** 누르고 있는 동안 원문을 보여 준다 */
    fun peekOriginal(peeking: Boolean) {
        scope.launch { js("window.__neko&&__neko.setShown(${!peeking})") }
    }

    /** 이 페이지를 저장해 둔 결과 없이 처음부터 다시 번역한다 */
    fun retranslate() {
        skipCache = true
        errorNoticed = false
        story.clear()
        cancelJobs()
        scope.launch { js("window.__neko&&__neko.reset()") }
    }

    fun destroy() {
        cancelJobs()
        webView.stopLoading()
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    /**
     * 등록한 사이트 안에서 보고 있는 페이지를 "마지막으로 보던 페이지"로 적어 둔다 — 다음에 그 사이트를 열면 여기서 이어 본다.
     * 광고나 로그인 때문에 잠깐 다른 사이트로 나간 주소는 적지 않는다.
     */
    private fun rememberPage() {
        val site = site ?: return
        val page = url
        if (!page.startsWith("http") || !isSameSite(page, site.url)) return
        val pageTitle = title
        scope.launch { app.sites.saveLastPage(site.id, page, pageTitle) }
    }

    private fun inject() {
        webView.evaluateJavascript(script.replace("__TOKEN__", token), null)
        webView.evaluateJavascript("window.__neko&&__neko.setEnabled($translating)", null)
    }

    /** 주소의 그림을 받는다. 방금 받았거나 받는 중이면 그것을 쓴다(이웃 그림은 곧 자기 차례에 또 필요하다). */
    private suspend fun imageAt(address: String, pageUrl: String): Bitmap? {
        keptImages[address]?.let { return it }
        val loading = loadingImages.getOrPut(address) {
            scope.async { fetchImage(app.http, address, pageUrl, webView.settings.userAgentString) }
        }
        val image = try {
            loading.await()
        } finally {
            loadingImages.remove(address)
        }
        if (image != null) {
            keptImages[address] = image
            while (keptImages.size > KEPT_IMAGES) keptImages.remove(keptImages.keys.first())
        }
        return image
    }

    /**
     * 그림 한 장의 번역을 시작한다. loadImage는 (그림, 같은 그림을 알아볼 키)를 주거나,
     * 다른 길로 다시 시도하게 했으면 null을 준다. order는 페이지 안에서의 세로 위치.
     */
    private fun startJob(requestToken: String, id: Int, order: Int, loadImage: suspend () -> Pair<Strip, String>?) {
        scope.launch {
            if (requestToken != token || !translating) return@launch
            val settings = app.settings.current()
            val config = settings.activeConfig() ?: return@launch
            jobs[id] = launch {
                try {
                    val context = if (settings.keepContext) story.also { it.title = title } else null
                    imageSlots.withPermit {
                        val (strip, imageKey) = loadImage() ?: return@withPermit
                        app.translator.translate(
                            // 원문 글자 종류가 다르면 찾아내는 글 덩이가 달라지므로 저장할 때도 구분한다
                            config, settings.lang, settings.script, strip, imageKey + "|" + settings.sourceScript,
                            useCache = !skipCache, story = context, order = order * ORDER_STEP,
                        ) { part ->
                            apply(id, part, done = false)
                        }
                        apply(id, emptyList(), done = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    fail(id, e.message ?: "번역하지 못했어요.")
                } finally {
                    jobs.remove(id)
                    working = jobs.size
                }
            }
            working = jobs.size
        }
    }

    private suspend fun apply(id: Int, bubbles: List<Bubble>, done: Boolean) =
        js("__neko.apply($id,${LenientJson.encodeToString(bubbles)},$done)")

    private suspend fun fail(id: Int, message: String) {
        js("__neko.fail($id,${LenientJson.encodeToString(message)})")
        if (!errorNoticed) {
            errorNoticed = true
            notices.emit(Notice(message))
        }
    }

    private fun cancelJobs() {
        jobs.values.toList().forEach { it.cancel() }
        jobs.clear()
        working = 0
    }

    /** 페이지에서 스크립트를 실행한다. 번역 작업은 다른 스레드에서 돌 수 있어 메인으로 넘겨서 부른다. */
    private suspend fun js(code: String) = withContext(Dispatchers.Main.immediate) {
        webView.evaluateJavascript(code, null)
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
