package com.kanenashitogeari.nekots.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.webkit.CookieManager
import com.kanenashitogeari.nekots.llm.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import java.util.Base64

// 이보다 큰 그림은 절반으로 줄여 읽는다(긴 웹툰 한 장이 메모리를 다 먹지 않게).
private const val MAX_PIXELS = 24_000_000L

/**
 * 페이지에 보이는 그림을 직접 내려받는다. 페이지 스크립트는 다른 서버의 그림 픽셀을 읽을 수 없어서
 * (브라우저 보안 규칙) 앱이 같은 주소를 다시 받는다. 그림 서버가 "어느 페이지에서 왔는지"를 보는 경우가 많아
 * Referer와 브라우저의 User-Agent를 그대로 붙인다. 못 받으면 null.
 */
suspend fun fetchImage(http: OkHttpClient, url: String, pageUrl: String, userAgent: String): Bitmap? {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", userAgent)
        .header("Referer", pageUrl)
        .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
    // 로그인 쿠키는 보고 있는 사이트와 같은 사이트의 그림에만 붙인다.
    // 페이지가 엉뚱한 사이트의 주소를 번역시켜 그 사이트에 로그인된 내용을 읽어 가는 일을 막는다.
    if (isSameSite(url, pageUrl)) {
        CookieManager.getInstance().getCookie(url)?.let { request.header("Cookie", it) }
    }
    val result = try {
        http.newCall(request.build()).await()
    } catch (e: IOException) {
        return null
    }
    return if (result.ok) decodeImage(result.bytes) else null
}

/** "data:image/jpeg;base64,...." → 그림. 형식이 아니면 null. */
suspend fun decodeDataUrl(dataUrl: String): Bitmap? = withContext(Dispatchers.Default) {
    val comma = dataUrl.indexOf(',')
    if (!dataUrl.startsWith("data:image/") || comma < 0 || !dataUrl.substring(0, comma).endsWith(";base64")) null
    else runCatching { Base64.getDecoder().decode(dataUrl.substring(comma + 1)) }.getOrNull()?.let { decodeImageBlocking(it) }
}

private suspend fun decodeImage(bytes: ByteArray): Bitmap? = withContext(Dispatchers.Default) { decodeImageBlocking(bytes) }

private fun decodeImageBlocking(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth.toLong() * bounds.outHeight / (sample * sample) > MAX_PIXELS) sample *= 2
    return runCatching {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()
}

/** 두 주소가 같은 사이트인가 — 등록 도메인(example.com, example.co.kr)이 같으면 같다고 본다. */
internal fun isSameSite(a: String, b: String): Boolean {
    val hostA = runCatching { URI(a).host }.getOrNull()?.lowercase() ?: return false
    val hostB = runCatching { URI(b).host }.getOrNull()?.lowercase() ?: return false
    return siteOf(hostA) == siteOf(hostB)
}

private fun siteOf(host: String): String {
    val labels = host.split('.')
    if (labels.size <= 2) return host
    // "co.kr", "com.cn", "ne.jp"처럼 국가 도메인 앞에 짧은 분류가 끼는 경우는 세 마디까지가 등록 도메인이다
    val twoPartSuffix = labels.last().length == 2 && labels[labels.size - 2].length <= 3
    return labels.takeLast(if (twoPartSuffix) 3 else 2).joinToString(".")
}
