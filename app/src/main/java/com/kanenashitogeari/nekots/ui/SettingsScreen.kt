package com.kanenashitogeari.nekots.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kanenashitogeari.nekots.BuildConfig
import com.kanenashitogeari.nekots.app
import com.kanenashitogeari.nekots.data.Settings
import com.kanenashitogeari.nekots.llm.LlmConfig
import com.kanenashitogeari.nekots.llm.LlmException
import com.kanenashitogeari.nekots.llm.ModelInfo
import com.kanenashitogeari.nekots.llm.PROVIDERS
import com.kanenashitogeari.nekots.llm.Provider
import com.kanenashitogeari.nekots.llm.TARGET_LANGS
import com.kanenashitogeari.nekots.translate.Script
import com.kanenashitogeari.nekots.update.UpdateState
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.app
    val loaded by app.settings.settings.collectAsStateWithLifecycle(initialValue = null)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "설정", onBack = onBack)
        val settings = loaded ?: return@Column
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            SectionTitle("번역 모델")
            ModelSection(settings)

            Spacer(Modifier.height(28.dp))
            SectionTitle("번역")
            TranslationSection(settings)

            Spacer(Modifier.height(28.dp))
            SectionTitle("앱")
            AppSection()
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 어느 회사의 어떤 모델로 번역할지, 그 회사의 API 키. 키와 모델은 회사마다 따로 기억한다. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelSection(settings: Settings) {
    val context = LocalContext.current
    val app = context.app
    val scope = rememberCoroutineScope()
    val provider = settings.provider
    var pickingModel by remember { mutableStateOf(false) }

    // 일곱 곳이 한눈에 보이게 줄바꿈한다(옆으로 미는 줄은 뒤쪽 회사가 있는지 알 수 없다)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PROVIDERS.forEach { candidate ->
            val selected = candidate.id == provider.id
            FilterChip(
                selected = selected,
                onClick = { app.scope.launch { app.settings.setProvider(candidate.id) } },
                label = { Text(candidate.name) },
                leadingIcon = if (selected) ({ Icon(Icons.Default.Check, contentDescription = null, Modifier.size(18.dp)) }) else null,
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary,
                    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        }
    }
    Spacer(Modifier.height(10.dp))

    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(provider.maker, style = MaterialTheme.typography.titleMedium)
            if (provider.note.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(provider.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(14.dp))

            if (provider.id == "custom") {
                SavedTextField(
                    key = "base-url",
                    saved = settings.customBaseUrl,
                    label = "서버 주소",
                    placeholder = "http://192.168.0.10:11434/v1",
                    keyboardType = KeyboardType.Uri,
                    onSave = { app.settings.setCustomBaseUrl(it) },
                )
                Spacer(Modifier.height(10.dp))
            }

            SavedTextField(
                key = "key-${provider.id}",
                saved = settings.keyOf(provider),
                label = if (provider.keyOptional) "API 키 (없으면 비워 두기)" else "API 키",
                placeholder = "여기에 붙여 넣기",
                keyboardType = KeyboardType.Password,
                secret = true,
                onSave = { app.settings.setApiKey(provider.id, it) },
            )
            if (provider.keyUrl.isNotBlank()) {
                TextButton(
                    onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(provider.keyUrl))) } },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    Text("키 발급 페이지 열기", color = MaterialTheme.colorScheme.secondary)
                }
            } else {
                Spacer(Modifier.height(12.dp))
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                Modifier.fillMaxWidth().clickable { pickingModel = true }.padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("모델", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        settings.modelOf(provider).ifBlank { "골라 주세요" },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text("바꾸기", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))

            ConnectionCheck(settings)
        }
    }

    if (pickingModel) {
        ModelPicker(
            settings = settings,
            provider = provider,
            onPick = { model ->
                pickingModel = false
                scope.launch { app.settings.setModel(provider.id, model) }
            },
            onDismiss = { pickingModel = false },
        )
    }
}

/** 지금 설정으로 모델에게 한마디 보내 본다 — 키·모델 이름이 맞는지 번역 전에 알 수 있게. */
@Composable
private fun ConnectionCheck(settings: Settings) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val config = settings.activeConfig()
    // null: 아직 안 해 봄 / 그 외: (성공 여부, 보여 줄 말). 설정이 바뀌면 지난 결과는 지운다.
    var result by remember(config) { mutableStateOf<Pair<Boolean, String>?>(null) }
    var checking by remember(config) { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
            enabled = config != null && !checking,
            onClick = {
                val active = config ?: return@OutlinedButton
                checking = true
                result = null
                scope.launch {
                    result = try {
                        app.llm.complete(active, "This is a connection test. Answer in JSON.", "Reply with the JSON object {\"ok\":true}")
                        true to "연결됐어요."
                    } catch (e: LlmException) {
                        false to (e.message ?: "연결하지 못했어요.")
                    }
                    checking = false
                }
            },
        ) { Text("연결 확인") }
        Spacer(Modifier.width(14.dp))
        if (checking) PawLoader(color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (config == null) {
            Text("키와 모델을 넣으면 확인할 수 있어요.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    result?.let { (ok, message) ->
        Spacer(Modifier.height(8.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun ModelPicker(settings: Settings, provider: Provider, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val current = settings.modelOf(provider)
    var typed by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    // 서버에서 받아 둔 목록이 있으면 그것, 없으면 미리 적어 둔 추천 모델
    val models = settings.modelLists[provider.id] ?: provider.suggested.map { ModelInfo(it) }
    val shown = models.filter { typed.isBlank() || it.id.contains(typed.trim(), ignoreCase = true) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
            Column(Modifier.padding(top = 20.dp, bottom = 8.dp)) {
                Text("${provider.name} 모델", Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    singleLine = true,
                    placeholder = { Text("찾거나 모델 이름 직접 입력") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
                Spacer(Modifier.height(8.dp))

                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    // 목록에 없는 이름을 쳤으면 그대로 쓸 수 있게 맨 위에 둔다
                    val custom = typed.trim()
                    if (custom.isNotEmpty() && models.none { it.id == custom }) {
                        item(key = "custom") {
                            ModelRow(title = "‘$custom’ 그대로 쓰기", detail = null, selected = false, enabled = true) { onPick(custom) }
                        }
                    }
                    items(shown, key = { it.id }) { model ->
                        ModelRow(
                            title = model.id,
                            // 그림을 못 읽는 모델은 만화 번역에 쓸 수 없다
                            detail = if (model.vision == false) "그림을 읽지 못해요" else null,
                            selected = model.id == current,
                            enabled = model.vision != false,
                        ) { onPick(model.id) }
                    }
                    if (shown.isEmpty() && custom.isEmpty()) {
                        item(key = "none") {
                            Text(
                                "아래 ‘목록 불러오기’로 쓸 수 있는 모델을 받아 오세요.",
                                Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                error?.let {
                    Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // 모델 이름은 자주 바뀐다. 이 키로 지금 쓸 수 있는 목록을 회사 서버에서 직접 받아 온다.
                    // 목록을 받는 데는 주소와 키만 있으면 된다(모델은 아직 안 골랐을 수 있다)
                    val baseUrl = settings.baseUrlOf(provider)
                    val apiKey = settings.keyOf(provider)
                    val config = LlmConfig(provider, baseUrl, apiKey, model = "")
                        .takeIf { baseUrl.isNotBlank() && (apiKey.isNotBlank() || provider.keyOptional) }
                    TextButton(
                        enabled = config != null && !loading,
                        onClick = {
                            val active = config ?: return@TextButton
                            loading = true
                            error = null
                            scope.launch {
                                try {
                                    val fetched = app.llm.listModels(active)
                                    if (fetched.isEmpty()) error = "받아 온 모델이 없어요." else app.settings.setModelList(provider.id, fetched)
                                } catch (e: LlmException) {
                                    error = e.message
                                }
                                loading = false
                            }
                        },
                    ) { Text(if (loading) "불러오는 중…" else "목록 불러오기") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("닫기") }
                }
                if (settings.keyOf(provider).isBlank() && !provider.keyOptional) {
                    Text(
                        "목록을 불러오려면 API 키를 먼저 넣어 주세요.",
                        Modifier.padding(horizontal = 20.dp).padding(bottom = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelRow(title: String, detail: String?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
        }
        if (selected) Icon(Icons.Default.Check, contentDescription = "선택됨", tint = MaterialTheme.colorScheme.secondary)
    }
}

@Composable
private fun TranslationSection(settings: Settings) {
    val app = LocalContext.current.app
    var pickingLang by remember { mutableStateOf(false) }
    var pickingScript by remember { mutableStateOf(false) }

    Panel(Modifier.fillMaxWidth()) {
        Column {
            Box {
                Row(
                    Modifier.fillMaxWidth().clickable { pickingScript = true }.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("원문 언어", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "보는 만화의 언어에 맞추면 말풍선 위치를 정확하게 찾아요.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(settings.script.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
                }
                DropdownMenu(expanded = pickingScript, onDismissRequest = { pickingScript = false }) {
                    Script.entries.forEach { script ->
                        DropdownMenuItem(
                            text = { Text(script.label) },
                            onClick = {
                                pickingScript = false
                                app.scope.launch { app.settings.setSourceScript(script.id) }
                            },
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Box {
                Row(
                    Modifier.fillMaxWidth().clickable { pickingLang = true }.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("번역할 언어", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text(settings.targetLang, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
                }
                DropdownMenu(expanded = pickingLang, onDismissRequest = { pickingLang = false }) {
                    TARGET_LANGS.forEach { lang ->
                        DropdownMenuItem(
                            text = { Text(lang.label) },
                            onClick = {
                                pickingLang = false
                                app.scope.launch { app.settings.setTargetLang(lang.label) }
                            },
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("사이트를 열면 바로 번역", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "꺼 두면 고양이 버튼을 눌렀을 때만 번역해요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.autoTranslate,
                    onCheckedChange = { on -> app.scope.launch { app.settings.setAutoTranslate(on) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.secondary),
                )
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("앞 장면에 이어서 번역", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "앞 대사를 함께 보내 이름과 말투가 장면마다 달라지지 않게 해요.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = settings.keepContext,
                    onCheckedChange = { on -> app.scope.launch { app.settings.setKeepContext(on) } },
                    colors = SwitchDefaults.colors(checkedTrackColor = MaterialTheme.colorScheme.secondary),
                )
            }
        }
    }
}

@Composable
private fun AppSection() {
    val app = LocalContext.current.app
    val scope = rememberCoroutineScope()
    val update by app.updater.state.collectAsStateWithLifecycle()
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) { cacheBytes = app.translationCache.sizeBytes() }

    UpdateBanner(Modifier.padding(bottom = 10.dp))
    Panel(Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("버전 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge)
                    val status = when (val current = update) {
                        UpdateState.Checking -> "확인하는 중…"
                        UpdateState.UpToDate -> "최신 버전이에요."
                        is UpdateState.Failed -> current.message
                        else -> null
                    }
                    if (status != null) {
                        Text(
                            status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (update is UpdateState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(enabled = update != UpdateState.Checking, onClick = { app.scope.launch { app.updater.check(quiet = false) } }) {
                    Text("업데이트 확인", color = MaterialTheme.colorScheme.secondary)
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("저장된 번역", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        cacheBytes?.let { "${formatSize(it)} · 다시 볼 때 기다리지 않게 남겨 둔 번역이에요." } ?: " ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    enabled = (cacheBytes ?: 0) > 0,
                    onClick = {
                        scope.launch {
                            app.translationCache.clear()
                            cacheBytes = app.translationCache.sizeBytes()
                        }
                    },
                ) { Text("지우기") }
            }
        }
    }
}

/**
 * 치는 대로 저장되는 입력 칸. key가 바뀌면(다른 회사를 고르면) 그 회사의 저장된 값으로 다시 채운다.
 * 저장은 앱 스코프에서 한다 — 치자마자 화면을 떠나도 마지막 글자까지 남는다.
 */
@Composable
private fun SavedTextField(
    key: String,
    saved: String,
    label: String,
    placeholder: String,
    keyboardType: KeyboardType,
    secret: Boolean = false,
    onSave: suspend (String) -> Unit,
) {
    val app = LocalContext.current.app
    var text by remember(key) { mutableStateOf(saved) }
    var revealed by remember(key) { mutableStateOf(false) }

    OutlinedTextField(
        value = text,
        onValueChange = { value ->
            text = value
            app.scope.launch { onSave(value) }
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        visualTransformation = if (secret && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (secret && text.isNotEmpty()) ({
            TextButton(onClick = { revealed = !revealed }) { Text(if (revealed) "숨기기" else "보기") }
        }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done, autoCorrectEnabled = false),
    )
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
