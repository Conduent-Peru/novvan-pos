package com.novvan.pos.core.network

import okhttp3.Interceptor
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

/**
 * A POS mutation must never be replayed by the HTTP stack. In OkHttp 4.12 the
 * HTTP 503/Retry-After:0 follow-up can bypass retryOnConnectionFailure(false),
 * while a one-shot body prevents that follow-up as well as HTTP/2 replay.
 */
internal object SingleAttemptBodyInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val body = request.body ?: return chain.proceed(request)
        val singleAttemptBody = object : RequestBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
        }
        return chain.proceed(request.newBuilder().method(request.method, singleAttemptBody).build())
    }
}
