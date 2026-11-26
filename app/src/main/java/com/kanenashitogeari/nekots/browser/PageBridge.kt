package com.kanenashitogeari.nekots.browser

import android.webkit.JavascriptInterface

/**
 * 페이지 스크립트(assets/neko.js)가 부르는 창구. WebView가 이 객체를 모든 프레임에 내보이므로
 * 받은 값은 믿지 않는다 — 요청이 우리 스크립트에서 온 것인지는 BrowserSession이 token으로 가린다.
 * 메서드는 WebView의 별도 스레드에서 불린다.
 */
class PageBridge(
    private val onRequest: (token: String, id: Int, order: Int, src: String, pageUrl: String, prevSrc: String, nextSrc: String) -> Unit,
    private val onData: (token: String, id: Int, order: Int, dataUrl: String) -> Unit,
    private val onExportFailed: (token: String, id: Int) -> Unit,
) {
    /**
     * 주소가 있는 그림을 번역해 달라. order는 페이지 안에서의 세로 위치(읽는 순서),
     * prevSrc·nextSrc는 바로 위아래에 빈틈없이 붙어 있는 그림의 주소(없으면 빈 글) — 잘린 말풍선을 이어 보는 데 쓴다.
     */
    @JavascriptInterface
    fun request(token: String, id: Int, order: Int, src: String, pageUrl: String, prevSrc: String, nextSrc: String) =
        onRequest(token, id, order, src, pageUrl, prevSrc, nextSrc)

    /** 주소가 없는(또는 앱이 못 받은) 그림의 픽셀을 data URL로 넘긴다 */
    @JavascriptInterface
    fun data(token: String, id: Int, order: Int, dataUrl: String) = onData(token, id, order, dataUrl)

    /** 페이지에서도 픽셀을 꺼낼 수 없었다 */
    @JavascriptInterface
    fun exportFailed(token: String, id: Int, reason: String) = onExportFailed(token, id)
}
