package com.kanenashitogeari.nekots.translate

import com.kanenashitogeari.nekots.data.LenientJson
import com.kanenashitogeari.nekots.llm.Lang
import com.kanenashitogeari.nekots.llm.LlmConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

// 프롬프트나 결과 형식을 바꾸면 올린다 — 예전 결과를 다시 쓰지 않게 된다.
private const val FORMAT_VERSION = 20
private const val MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

/**
 * 한 번 번역한 그림의 결과를 파일로 남긴다. 같은 화를 다시 열거나 뒤로 갔다 올 때
 * 기다리지도, 돈을 다시 내지도 않는다. 모델·언어가 바뀌면 다른 결과로 본다.
 */
class TranslationCache(private val dir: File) {
    fun keyOf(imageKey: String, config: LlmConfig, lang: Lang): String {
        val source = "$FORMAT_VERSION|${config.provider.id}|${config.model}|${lang.label}|$imageKey"
        return MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    suspend fun read(key: String): List<Bubble>? = withContext(Dispatchers.IO) {
        val file = File(dir, "$key.json")
        if (!file.exists()) null
        else runCatching { LenientJson.decodeFromString<List<Bubble>>(file.readText()) }.getOrNull()
    }

    suspend fun write(key: String, bubbles: List<Bubble>) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        File(dir, "$key.json").writeText(LenientJson.encodeToString(bubbles))
    }

    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) { dir.listFiles()?.sumOf { it.length() } ?: 0L }

    suspend fun clear() = withContext(Dispatchers.IO) { dir.listFiles()?.forEach { it.delete() }; Unit }

    /** 한 달 넘게 안 쓴 결과는 지운다(앱을 켤 때 한 번). */
    suspend fun pruneOld() = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        dir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
        Unit
    }
}
