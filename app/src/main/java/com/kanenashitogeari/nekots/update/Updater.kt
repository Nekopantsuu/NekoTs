package com.kanenashitogeari.nekots.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.kanenashitogeari.nekots.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

data class Release(val version: String, val notes: String, val apkUrl: String)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: Release) : UpdateState
    /** progress: 0~1, 크기를 모르면 null */
    data class Downloading(val release: Release, val progress: Float?) : UpdateState
    data class Ready(val release: Release, val apk: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

@Serializable
private data class GithubRelease(
    @SerialName("tag_name") val tagName: String,
    val body: String? = null,
    val assets: List<GithubAsset> = emptyList(),
)

@Serializable
private data class GithubAsset(val name: String, @SerialName("browser_download_url") val url: String)

/**
 * GitHub 릴리스에서 새 버전을 찾아 내려받고 설치 화면을 띄운다.
 * 스토어 없이 APK로 쓰는 앱이라 업데이트 통로가 이것뿐이다 — 릴리스는 .github/workflows/release.yml이 만든다.
 * 저장소(BuildConfig.UPDATE_REPO)는 공개여야 한다(로그인 없이 읽는다).
 */
class Updater(private val context: Context, private val http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state

    /** quiet: 앱을 켤 때 조용히 확인하는 경우 — 실패해도 화면에 알리지 않는다. */
    suspend fun check(quiet: Boolean) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Ready) return
        if (!quiet) _state.value = UpdateState.Checking
        val latest = runCatching { fetchLatest() }
        _state.value = latest.fold(
            onSuccess = { release ->
                if (release != null && isNewerVersion(release.version, BuildConfig.VERSION_NAME)) UpdateState.Available(release)
                else if (quiet) UpdateState.Idle else UpdateState.UpToDate
            },
            onFailure = { if (quiet) UpdateState.Idle else UpdateState.Failed("새 버전을 확인하지 못했어요. 인터넷 연결을 확인해 주세요.") },
        )
    }

    private suspend fun fetchLatest(): Release? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .build()
        http.newCall(request).execute().use { response ->
            // 릴리스가 아직 하나도 없으면 404
            if (response.code == 404) return@withContext null
            check(response.isSuccessful) { "GitHub ${response.code}" }
            val release = json.decodeFromString<GithubRelease>(response.body!!.string())
            val apk = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@withContext null
            Release(release.tagName.removePrefix("v"), plainNotes(release.body.orEmpty()), apk.url)
        }
    }

    suspend fun download(release: Release) {
        _state.value = UpdateState.Downloading(release, 0f)
        val result = runCatching {
            withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val target = File(dir, "NekoTs-${release.version}.apk")
                http.newCall(Request.Builder().url(release.apkUrl).build()).execute().use { response ->
                    check(response.isSuccessful) { "다운로드 ${response.code}" }
                    val body = response.body!!
                    val total = body.contentLength()
                    body.byteStream().use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                done += read
                                _state.value = UpdateState.Downloading(release, if (total > 0) done.toFloat() / total else null)
                            }
                        }
                    }
                }
                target
            }
        }
        _state.value = result.fold(
            onSuccess = { UpdateState.Ready(release, it) },
            onFailure = { UpdateState.Failed("내려받지 못했어요. 다시 시도해 주세요.") },
        )
    }

    /**
     * 설치 화면을 띄운다. "이 앱이 앱을 설치하도록 허용"이 꺼져 있으면 그 설정 화면을 먼저 열고 false를 돌려준다
     * — 허용하고 돌아와 다시 누르면 된다.
     */
    fun install(apk: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }
}

/**
 * 릴리스 설명(마크다운)을 배너에 보일 평문으로 다듬는다. GitHub가 자동으로 만든 설명에는
 * 제목 기호·링크·"Full Changelog" 줄이 섞여 있어 그대로 보이면 지저분하다.
 */
fun plainNotes(markdown: String): String =
    markdown.lineSequence()
        .map { line ->
            line.replace(Regex("<[^>]+>"), "")
                .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
                .replace(Regex("[*`]|&nbsp;"), "")
                .replace(Regex("^\\s*#+\\s*"), "")
                .replace(Regex("^\\s*[-+]\\s+"), "· ")
                .trim()
        }
        .filter { it.isNotEmpty() && !it.startsWith("Full Changelog") && !it.startsWith("What's Changed") && it != "---" }
        .joinToString("\n")

/** "1.2.10"이 "1.2.9"보다 새 버전인가. 숫자가 아닌 꼬리("-debug")는 무시한다. */
fun isNewerVersion(candidate: String, current: String): Boolean {
    fun parts(version: String) = version.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(candidate)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
        if (diff != 0) return diff > 0
    }
    return false
}
