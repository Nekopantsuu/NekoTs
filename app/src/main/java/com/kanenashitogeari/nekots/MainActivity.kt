package com.kanenashitogeari.nekots

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kanenashitogeari.nekots.browser.BrowserSession
import com.kanenashitogeari.nekots.data.Site
import com.kanenashitogeari.nekots.data.hostOf
import com.kanenashitogeari.nekots.ui.BrowserScreen
import com.kanenashitogeari.nekots.ui.HomeScreen
import com.kanenashitogeari.nekots.ui.SettingsScreen
import com.kanenashitogeari.nekots.ui.SiteEditScreen
import com.kanenashitogeari.nekots.ui.theme.NekoTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NekoTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    NekoNavigation()
                }
            }
        }
    }
}

/** 화면 넷뿐이라 내비게이션 라이브러리 없이 목록 하나로 쌓고 뺀다. */
private sealed interface Screen {
    data object Home : Screen
    data object Settings : Screen
    data class SiteEdit(val editing: Site?, val url: String = "", val name: String = "") : Screen

    /** data class가 아니다 — 같은 주소를 두 번 열어도 서로 다른 화면(다른 WebView)이어야 한다. */
    class Browser(val url: String, val site: Site?) : Screen
}

@Composable
private fun NekoNavigation() {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    // 브라우저 화면의 WebView는 그 위에 설정 화면이 올라와 있는 동안에도 살아 있어야 한다(보던 자리 유지).
    // 그래서 화면이 아니라 여기서 들고 있다가, 스택에서 빠질 때 없앤다.
    val sessions = remember { HashMap<Screen.Browser, BrowserSession>() }
    val sites by app.sites.sites.collectAsStateWithLifecycle(initialValue = emptyList())

    fun pop() {
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
    }

    LaunchedEffect(Unit) {
        app.translationCache.pruneOld()
        // 디버그 빌드는 배포판과 서명이 달라 어차피 덮어쓸 수 없다
        if (!BuildConfig.DEBUG) app.updater.check(quiet = true)
    }
    DisposableEffect(Unit) {
        onDispose { sessions.values.forEach { it.destroy() }; sessions.clear() }
    }

    BackHandler(enabled = stack.size > 1) { pop() }

    AnimatedContent(
        targetState = stack.last(),
        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
        label = "screen",
    ) { screen ->
        when (screen) {
            Screen.Home -> HomeScreen(
                // 보던 페이지가 있으면 거기서 이어 본다
                onOpenSite = { site -> stack += Screen.Browser(if (site.canResume) site.lastUrl else site.url, site) },
                onOpenSiteHome = { site -> stack += Screen.Browser(site.url, site) },
                onAddSite = { stack += Screen.SiteEdit(editing = null) },
                onEditSite = { site -> stack += Screen.SiteEdit(editing = site) },
                onOpenSettings = { stack += Screen.Settings },
            )

            Screen.Settings -> SettingsScreen(onBack = ::pop)

            is Screen.SiteEdit -> SiteEditScreen(screen.editing, screen.url, screen.name, onDone = ::pop)

            is Screen.Browser -> {
                val session = remember(screen) {
                    sessions.getOrPut(screen) {
                        BrowserSession(context, scope, screen.site).also {
                            it.load(screen.url)
                            it.startTranslatingIfAuto()
                        }
                    }
                }
                // 화면이 사라질 때: 스택에서 빠진 것이면(닫음) WebView를 없애고, 설정에 가려진 것뿐이면 둔다.
                // 닫는 애니메이션이 끝난 뒤에 불리므로, 아직 화면에 붙어 있는 WebView를 없애는 일이 없다.
                DisposableEffect(screen) {
                    onDispose { if (screen !in stack) sessions.remove(screen)?.destroy() }
                }
                BrowserScreen(
                    session = session,
                    registered = sites.any { hostOf(it.url) == hostOf(session.url) },
                    onClose = ::pop,
                    onRegister = { url, title -> stack += Screen.SiteEdit(editing = null, url = url, name = title) },
                    onOpenSettings = { stack += Screen.Settings },
                )
            }
        }
    }
}
