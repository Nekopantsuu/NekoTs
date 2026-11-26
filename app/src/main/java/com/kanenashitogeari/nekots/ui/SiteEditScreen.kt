package com.kanenashitogeari.nekots.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.kanenashitogeari.nekots.app
import com.kanenashitogeari.nekots.data.Site
import com.kanenashitogeari.nekots.data.SiteStore
import com.kanenashitogeari.nekots.data.hostOf
import com.kanenashitogeari.nekots.data.normalizeUrl
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 만화 사이트를 등록하거나 고친다. editing이 null이면 새로 등록.
 * 주소만 넣어도 된다 — 이름을 비우면 주소에서 따 온다.
 */
@Composable
fun SiteEditScreen(editing: Site?, initialUrl: String, initialName: String, onDone: () -> Unit) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(editing?.url ?: initialUrl) }
    var name by remember { mutableStateOf(editing?.name ?: initialName) }
    var urlError by remember { mutableStateOf<String?>(null) }
    val urlFocus = remember { FocusRequester() }

    fun save() {
        val normalized = normalizeUrl(url)
        if (normalized == null) {
            urlError = "주소를 다시 확인해 주세요. 예: manga.example.com"
            return
        }
        scope.launch {
            val duplicate = app.sites.sites.first().any { it.id != editing?.id && it.url.trimEnd('/') == normalized.trimEnd('/') }
            if (duplicate) {
                urlError = "이미 등록한 주소예요."
                return@launch
            }
            val newName = name.trim().ifEmpty { hostOf(normalized) }
            app.sites.save(
                when {
                    editing == null -> Site(id = SiteStore.newId(), name = newName, url = normalized)
                    // 다른 사이트로 바꿨으면 예전 사이트에서 보던 페이지는 버린다
                    hostOf(editing.url) != hostOf(normalized) -> Site(id = editing.id, name = newName, url = normalized)
                    else -> editing.copy(name = newName, url = normalized)
                },
            )
            onDone()
        }
    }

    // 새로 등록할 때는 바로 주소를 칠 수 있게 한다
    LaunchedEffect(Unit) { if (editing == null && initialUrl.isEmpty()) urlFocus.requestFocus() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = if (editing == null) "사이트 등록" else "사이트 고치기", onBack = onDone)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it; urlError = null },
                modifier = Modifier.fillMaxWidth().focusRequester(urlFocus),
                label = { Text("주소") },
                placeholder = { Text("manga.example.com") },
                singleLine = true,
                isError = urlError != null,
                supportingText = { Text(urlError ?: "만화 목록이 보이는 페이지의 주소를 넣으면 편해요.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("이름") },
                placeholder = { Text(normalizeUrl(url)?.let(::hostOf) ?: "목록에 보일 이름") },
                singleLine = true,
                supportingText = { Text("비워 두면 주소로 이름을 붙여요.") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
            )
        }
        Button(
            onClick = ::save,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 20.dp, vertical = 16.dp).height(52.dp),
            shape = MaterialTheme.shapes.medium,
        ) {
            Text(if (editing == null) "등록" else "저장")
        }
    }
}
