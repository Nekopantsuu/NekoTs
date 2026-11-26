package com.kanenashitogeari.nekots.llm

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class HttpResult(val code: Int, val bytes: ByteArray) {
    val ok: Boolean get() = code in 200..299
    val text: String get() = String(bytes)
}

/** 코루틴이 취소되면 요청도 끊는다 — 페이지를 떠났는데 번역 요청이 계속 돌며 크레딧을 쓰는 일을 막는다. */
suspend fun Call.await(): HttpResult = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use { HttpResult(it.code, it.body?.bytes() ?: ByteArray(0)) }
            } catch (e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
                return
            }
            if (continuation.isActive) continuation.resume(result)
        }
    })
}
