package com.kanenashitogeari.nekots.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kanenashitogeari.nekots.app
import com.kanenashitogeari.nekots.data.Site
import com.kanenashitogeari.nekots.data.hostOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 첫 화면: 내가 등록한 만화 사이트 목록. 누르면 그 사이트가 열린다. */
@Composable
fun HomeScreen(
    onOpenSite: (Site) -> Unit,
    onOpenSiteHome: (Site) -> Unit,
    onAddSite: () -> Unit,
    onEditSite: (Site) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val app = LocalContext.current.app
    // null은 "아직 읽는 중" — 빈 목록과 구분해야 빈 화면 그림이 깜빡 보이지 않는다
    val sites by app.sites.sites.collectAsStateWithLifecycle(initialValue = null)
    val settings by app.settings.settings.collectAsStateWithLifecycle(initialValue = null)
    var deleting by remember { mutableStateOf<Site?>(null) }

    Scaffold(
        topBar = {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().height(64.dp).padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CatFace(Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
                Text("NekoTs", fontSize = 24.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.6).sp)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, contentDescription = "설정") }
            }
        },
        floatingActionButton = {
            if (!sites.isNullOrEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = onAddSite,
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("사이트 추가") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            }
        },
    ) { padding ->
        val list = sites ?: return@Scaffold
        // 번역 준비가 안 됐으면(키 없음) 목록 위에서 알려 준다 — 사이트를 열고 나서야 알게 하지 않는다
        val needsKey = settings?.activeConfig() == null && settings != null

        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "update") { UpdateBanner() }
            if (needsKey) item(key = "key") { KeyNotice(onOpenSettings) }

            if (list.isEmpty()) {
                item(key = "empty") { EmptySites(onAddSite) }
            } else {
                item(key = "title") {
                    Text(
                        "내 만화 사이트 ${list.size}",
                        Modifier.padding(start = 4.dp, top = 8.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(list, key = { it.id }) { site ->
                    SiteRow(
                        site,
                        onOpen = { onOpenSite(site) },
                        onOpenHome = { onOpenSiteHome(site) },
                        onEdit = { onEditSite(site) },
                        onDelete = { deleting = site },
                    )
                }
            }
        }
    }

    deleting?.let { site ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("목록에서 지울까요?") },
            text = { Text("‘${site.name}’을(를) 지워요. 사이트 로그인 상태나 번역 기록은 그대로 남아요.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    app.scope.launch { app.sites.delete(site.id) }
                }) { Text("지우기", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("취소") } },
        )
    }
}

@Composable
private fun SiteRow(site: Site, onOpen: () -> Unit, onOpenHome: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Panel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.clickable(onClick = onOpen).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SiteIcon(site)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(site.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    hostOf(site.url),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 누르면 어디가 열리는지 미리 보여 준다
                if (site.canResume) {
                    Text(
                        "이어 보기 · ${site.lastTitle.ifBlank { site.lastUrl }}",
                        Modifier.padding(top = 2.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "${site.name} 더보기", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (site.canResume) {
                        DropdownMenuItem(text = { Text("처음 페이지로 열기") }, onClick = { menuOpen = false; onOpenHome() })
                    }
                    DropdownMenuItem(text = { Text("고치기") }, onClick = { menuOpen = false; onEdit() })
                    DropdownMenuItem(text = { Text("지우기") }, onClick = { menuOpen = false; onDelete() })
                }
            }
        }
    }
}

/** 사이트를 열었을 때 받아 둔 아이콘. 아직 없으면 이름 첫 글자. */
@Composable
private fun SiteIcon(site: Site) {
    val file = LocalContext.current.app.sites.iconFile(site.id)
    val icon by produceState<ImageBitmap?>(initialValue = null, site.id) {
        value = withContext(Dispatchers.IO) {
            if (file.exists()) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null
        }
    }
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = icon
        if (loaded != null) Image(loaded, contentDescription = null, Modifier.size(26.dp))
        else Text(site.name.take(1).uppercase(), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun KeyNotice(onOpenSettings: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "번역하려면 AI 모델의 API 키가 필요해요.",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onOpenSettings) { Text("키 등록", color = MaterialTheme.colorScheme.secondary) }
        }
    }
}

@Composable
private fun EmptySites(onAddSite: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 72.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LoafCat(Modifier.width(190.dp))
        Spacer(Modifier.height(28.dp))
        Text("아직 등록한 사이트가 없어요", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            "자주 보는 만화 사이트를 등록해 두면\n여기서 바로 열고 번역해서 볼 수 있어요.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onAddSite, contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp)) {
            Text("첫 사이트 등록하기")
        }
    }
}
