package com.kanenashitogeari.nekots

import android.app.Application
import android.content.Context
import com.kanenashitogeari.nekots.data.SettingsStore
import com.kanenashitogeari.nekots.data.SiteStore
import com.kanenashitogeari.nekots.llm.LlmClient
import com.kanenashitogeari.nekots.translate.Ocr
import com.kanenashitogeari.nekots.translate.TextDetector
import com.kanenashitogeari.nekots.translate.TranslationCache
import com.kanenashitogeari.nekots.translate.Translator
import com.kanenashitogeari.nekots.update.Updater
import kotlinx.coroutines.MainScope
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** 앱 전체가 함께 쓰는 것들. 화면이 몇 개 안 돼서 DI 프레임워크 없이 여기서 한 번씩만 만든다. */
class NekoApp : Application() {
    /** 화면을 떠나도 끝까지 가야 하는 일(설정 저장, 업데이트 내려받기)에 쓴다 */
    val scope = MainScope()
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            // 그림을 읽고 번역하는 응답은 오래 걸린다
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
    }
    val sites by lazy { SiteStore(this) }
    val settings by lazy { SettingsStore(this) }
    val llm by lazy { LlmClient(http) }
    val translationCache by lazy { TranslationCache(File(cacheDir, "translations")) }
    val translator by lazy { Translator(llm, translationCache, Ocr(TextDetector(this))) }
    val updater by lazy { Updater(this, http) }
}

val Context.app: NekoApp get() = applicationContext as NekoApp
