package com.kanenashitogeari.nekots.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kanenashitogeari.nekots.app
import com.kanenashitogeari.nekots.update.UpdateState
import kotlinx.coroutines.launch

/** 새 버전이 있을 때만 나타난다. 누르면 내려받고 곧바로 설치 화면을 띄운다. */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    val app = LocalContext.current.app
    val state by app.updater.state.collectAsStateWithLifecycle()
    val release = when (val current = state) {
        is UpdateState.Available -> current.release
        is UpdateState.Downloading -> current.release
        is UpdateState.Ready -> current.release
        else -> return
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("새 버전 ${release.version}이 나왔어요", style = MaterialTheme.typography.titleMedium)
            if (release.notes.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(release.notes, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(12.dp))
            when (val current = state) {
                is UpdateState.Downloading -> {
                    val progress = current.progress
                    if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (progress == null) "내려받는 중" else "내려받는 중 ${(progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                is UpdateState.Ready -> Button(onClick = { app.updater.install(current.apk) }) { Text("설치하기") }
                else -> Button(
                    onClick = {
                        // 화면을 떠나도 내려받기는 계속돼야 해서 앱 스코프에서 돌린다
                        app.scope.launch {
                            app.updater.download(release)
                            (app.updater.state.value as? UpdateState.Ready)?.let { app.updater.install(it.apk) }
                        }
                    },
                ) { Text("업데이트") }
            }
        }
    }
}
