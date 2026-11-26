package com.kanenashitogeari.nekots.data

import android.content.Context
import android.graphics.Bitmap
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.URI
import java.util.UUID

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "neko")

val LenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

/**
 * lastUrl·lastTitle: 이 사이트에서 마지막으로 보던 페이지. 다음에 열면 거기서 이어 본다(없으면 빈 글).
 */
@Serializable
data class Site(
    val id: String,
    val name: String,
    val url: String,
    val lastUrl: String = "",
    val lastTitle: String = "",
) {
    /** 이어 볼 페이지가 따로 있는가(등록한 주소 그대로면 이어 볼 것이 없다) */
    val canResume: Boolean get() = lastUrl.isNotEmpty() && lastUrl.trimEnd('/') != url.trimEnd('/')
}

/** 내가 등록한 만화 사이트 목록. 몇십 개 수준이라 통째로 JSON 한 줄로 저장한다. */
class SiteStore(private val context: Context) {
    private val key = stringPreferencesKey("sites")

    val sites: Flow<List<Site>> = context.dataStore.data.map { prefs -> decode(prefs[key]) }

    /** 새 사이트는 맨 뒤에 붙고, 있던 사이트는 제자리에서 바뀐다. */
    suspend fun save(site: Site) {
        context.dataStore.edit { prefs ->
            val current = decode(prefs[key])
            val updated =
                if (current.any { it.id == site.id }) current.map { if (it.id == site.id) site else it }
                else current + site
            prefs[key] = LenientJson.encodeToString(updated)
        }
    }

    /** 보던 페이지를 기억해 둔다. 그 사이 사이트가 지워졌으면 아무 일도 없다. */
    suspend fun saveLastPage(siteId: String, pageUrl: String, pageTitle: String) {
        context.dataStore.edit { prefs ->
            val current = decode(prefs[key])
            val site = current.firstOrNull { it.id == siteId } ?: return@edit
            if (site.lastUrl == pageUrl && site.lastTitle == pageTitle) return@edit
            prefs[key] = LenientJson.encodeToString(
                current.map { if (it.id == siteId) it.copy(lastUrl = pageUrl, lastTitle = pageTitle) else it },
            )
        }
    }

    suspend fun delete(id: String) {
        context.dataStore.edit { prefs ->
            prefs[key] = LenientJson.encodeToString(decode(prefs[key]).filterNot { it.id == id })
        }
        withContext(Dispatchers.IO) { iconFile(id).delete() }
    }

    fun iconFile(siteId: String): File = File(context.filesDir, "icons/$siteId.png")

    suspend fun saveIcon(siteId: String, icon: Bitmap) = withContext(Dispatchers.IO) {
        val file = iconFile(siteId)
        file.parentFile?.mkdirs()
        file.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun decode(raw: String?): List<Site> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { LenientJson.decodeFromString<List<Site>>(raw) }.getOrDefault(emptyList())

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
    }
}

/**
 * 사용자가 친 주소를 열 수 있는 주소로 다듬는다. "manga.example.com" → "https://manga.example.com".
 * 주소로 볼 수 없으면 null.
 */
fun normalizeUrl(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val withScheme = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)) trimmed else "https://$trimmed"
    val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    // 점이 하나도 없는 "abc" 같은 건 주소가 아니다(localhost와 IP는 허용)
    if (!host.contains('.') && host != "localhost") return null
    return withScheme
}

/** 목록에 보여 줄 짧은 주소: "www."를 뗀 호스트 */
fun hostOf(url: String): String =
    runCatching { URI(url).host }.getOrNull()?.removePrefix("www.") ?: url
