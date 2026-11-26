package com.kanenashitogeari.nekots.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kanenashitogeari.nekots.app
import com.kanenashitogeari.nekots.browser.BrowserSession
import com.kanenashitogeari.nekots.data.hostOf
import com.kanenashitogeari.nekots.data.normalizeUrl
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 만화 사이트를 보는 화면. 위에는 얇은 주소 줄, 오른쪽 아래에는 번역을 켜고 끄는 고양이 버튼.
 * registered: 지금 사이트가 이미 등록돼 있는가(메뉴에 "등록" 항목을 보일지).
 */
@Composable
fun BrowserScreen(
    session: BrowserSession,
    registered: Boolean,
    onClose: () -> Unit,
    onRegister: (url: String, title: String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val snackbars = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }
    var editingAddress by remember { mutableStateOf(false) }
    val app = context.app
    // null은 아직 읽는 중 — 그동안은 버튼을 그리지 않는다(숨겨 둔 버튼이 잠깐 나왔다 들어가지 않게)
    val buttonHidden by remember { app.settings.settings.map { it.buttonHidden } }.collectAsStateWithLifecycle(initialValue = null)

    // 뒤로 가기는 페이지 안에서 먼저 쓰고, 더 갈 곳이 없으면 화면을 닫는다
    BackHandler(enabled = session.canGoBack) { session.webView.goBack() }

    // 앱이 뒤로 가면 페이지의 타이머·영상도 멈춘다
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> session.webView.onResume()
                Lifecycle.Event.ON_PAUSE -> session.webView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(session) {
        session.notices.collect { notice ->
            val result = snackbars.showSnackbar(
                message = notice.message,
                actionLabel = if (notice.needsKey) "설정" else null,
                duration = if (notice.needsKey) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) onOpenSettings()
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, contentDescription = "닫고 목록으로") }
            // 주소 줄: 누르면 다른 주소를 칠 수 있다
            Column(
                Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClickLabel = "주소 입력") { editingAddress = true }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    session.title.ifBlank { hostOf(session.url) },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    hostOf(session.url),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { session.webView.reload() }) { Icon(Icons.Default.Refresh, contentDescription = "새로 고침") }
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Default.MoreVert, contentDescription = "더보기") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (!registered) {
                        DropdownMenuItem(
                            text = { Text("이 사이트 등록") },
                            onClick = { menuOpen = false; onRegister(session.url, session.title) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("다시 번역") },
                        enabled = session.translating,
                        onClick = { menuOpen = false; session.retranslate() },
                    )
                    DropdownMenuItem(
                        text = { Text(if (buttonHidden == true) "번역 버튼 보이기" else "번역 버튼 숨기기") },
                        onClick = {
                            menuOpen = false
                            val hide = buttonHidden != true
                            app.scope.launch { app.settings.setButtonHidden(hide) }
                        },
                    )
                    DropdownMenuItem(text = { Text("주소 복사") }, onClick = {
                        menuOpen = false
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("주소", session.url))
                    })
                    DropdownMenuItem(text = { Text("다른 브라우저로 열기") }, onClick = {
                        menuOpen = false
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.url))) }
                    })
                    DropdownMenuItem(text = { Text("번역 설정") }, onClick = { menuOpen = false; onOpenSettings() })
                }
            }
        }

        // 읽는 동안에는 줄 하나, 다 읽으면 구분선만 남긴다(높이가 바뀌면 페이지가 흔들린다)
        if (session.progress in 1..99) {
            LinearProgressIndicator(
                progress = { session.progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = MaterialTheme.colorScheme.secondary,
                trackColor = MaterialTheme.colorScheme.outlineVariant,
                drawStopIndicator = {},
            )
        } else {
            HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outlineVariant)
        }

        Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().imePadding()) {
            AndroidView(
                factory = {
                    // 설정에 다녀오는 동안 떼어 둔 같은 WebView를 다시 붙인다(페이지를 다시 읽지 않는다)
                    session.webView.also { (it.parent as? ViewGroup)?.removeView(it) }
                },
                modifier = Modifier.fillMaxSize(),
            )
            TranslateButton(session, buttonHidden, Modifier.align(Alignment.BottomEnd).padding(bottom = BUTTON_BOTTOM))
            SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp))
        }
    }

    if (editingAddress) {
        AddressDialog(
            current = session.url,
            onDismiss = { editingAddress = false },
            onGo = { address -> editingAddress = false; session.load(address) },
        )
    }
}

private val BUTTON_SIZE = 52.dp
private val BUTTON_MARGIN = 12.dp
// 사이트의 아래쪽 메뉴(이전·다음 화)와 겹치지 않게 조금 올려 둔다
private val BUTTON_BOTTOM = 72.dp
// 버튼을 오른쪽으로 이만큼 밀면 숨는다
private val HIDE_SWIPE = 20.dp

/**
 * 번역 스위치. 꺼져 있으면 조는 고양이, 켜면 눈을 뜨고, 번역하는 동안은 눈이 좌우로 움직이며 남은 장 수가 붙는다.
 * 켜진 채로 길게 누르고 있으면 그동안 원문이 보인다.
 *
 * 페이지의 버튼을 가릴 때는 숨길 수 있다: 버튼을 오른쪽으로 밀거나 메뉴에서 "번역 버튼 숨기기".
 * 숨기면 화면 오른쪽 끝에 가는 손잡이만 남고, 손잡이를 누르면 다시 나온다. 숨겨도 번역은 하던 대로 계속된다.
 * hidden이 null이면 아직 설정을 읽는 중이다.
 */
@Composable
private fun TranslateButton(session: BrowserSession, hidden: Boolean?, modifier: Modifier = Modifier) {
    val app = LocalContext.current.app
    val on = session.translating
    val busy = on && session.working > 0
    val container = if (on) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.inverseSurface
    val content = if (on) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.inverseOnSurface
    fun setHidden(hide: Boolean) {
        app.scope.launch { app.settings.setButtonHidden(hide) }
    }

    Box(modifier, contentAlignment = Alignment.CenterEnd) {
        // 숨겼을 때 남는 손잡이. 번역이 켜져 있으면 감색이라 상태는 알 수 있다.
        AnimatedVisibility(visible = hidden == true, enter = fadeIn(), exit = fadeOut()) {
            Surface(
                modifier = Modifier
                    .size(width = 18.dp, height = BUTTON_SIZE)
                    .semantics { contentDescription = "번역 버튼 보이기" }
                    .clickable { setHidden(false) },
                shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp),
                color = container.copy(alpha = 0.78f),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("‹", color = content, style = MaterialTheme.typography.titleMedium)
                }
            }
        }

        AnimatedVisibility(
            visible = hidden == false,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
        ) {
            Box(Modifier.padding(end = BUTTON_MARGIN, top = 6.dp, start = 6.dp)) {
                Surface(
                    modifier = Modifier
                        .size(BUTTON_SIZE)
                        .semantics {
                            role = Role.Switch
                            contentDescription = if (on) "번역 끄기. 길게 누르면 원문 보기" else "번역 켜기"
                        }
                        .pointerInput(Unit) {
                            var pushed = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { pushed = 0f },
                                onDragEnd = { if (pushed > HIDE_SWIPE.toPx()) setHidden(true) },
                            ) { change, amount ->
                                change.consume()
                                pushed += amount
                            }
                        }
                        .pointerInput(on) {
                            detectTapGestures(
                                onTap = { session.setTranslating(!on) },
                                onLongPress = { if (on) session.peekOriginal(true) },
                                onPress = {
                                    tryAwaitRelease()
                                    session.peekOriginal(false)
                                },
                            )
                        },
                    shape = CircleShape,
                    color = container,
                    shadowElevation = 6.dp,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        CatFace(
                            Modifier.size(30.dp),
                            fur = content,
                            eyes = container,
                            accent = if (on) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.secondary,
                            mood = when {
                                busy -> CatMood.Working
                                on -> CatMood.Awake
                                else -> CatMood.Asleep
                            },
                        )
                    }
                }
                // 번역이 남은 그림 수
                if (busy) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                    ) {
                        Text(
                            session.working.toString(),
                            Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AddressDialog(current: String, onDismiss: () -> Unit, onGo: (String) -> Unit) {
    // 열자마자 주소 전체를 선택해 둔다 — 바로 치면 새 주소로 바뀐다(브라우저 주소 줄과 같은 동작)
    var field by remember { mutableStateOf(TextFieldValue(current, selection = TextRange(0, current.length))) }
    var invalid by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go() {
        val address = normalizeUrl(field.text)
        if (address == null) invalid = true else onGo(address)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("주소로 이동") },
        text = {
            OutlinedTextField(
                value = field,
                onValueChange = { field = it; invalid = false },
                modifier = Modifier.focusRequester(focus),
                singleLine = true,
                isError = invalid,
                supportingText = if (invalid) ({ Text("주소를 다시 확인해 주세요.") }) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
            )
        },
        confirmButton = { TextButton(onClick = ::go) { Text("이동") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("취소") } },
    )
}
