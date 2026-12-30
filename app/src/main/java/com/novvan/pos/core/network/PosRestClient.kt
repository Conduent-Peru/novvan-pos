package com.novvan.pos.core.network

import java.net.URI
import java.net.URISyntaxException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

class PosRestClient(baseUrl: String, private val connectionDiagnostics: ConnectionDiagnostics? = null) {
    val baseUrl: String = normalizePosBaseUrl(baseUrl).toString()
    private val transportFailure = MutableStateFlow(false)
    internal val connectionFailed = transportFailure.asStateFlow()

    internal val httpClient: OkHttpClient = OkHttpClient.Builder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .eventListenerFactory {
            object : EventListener() {
                private var status = 0
                override fun responseHeadersEnd(call: Call, response: Response) {
                    status = response.code
                }
                override fun callEnd(call: Call) {
                    if (!call.isCanceled()) transportFailure.value = isTemporaryHttpFailure(status)
                }
                override fun callFailed(call: Call, ioe: IOException) {
                    if (!call.isCanceled() || ioe is InterruptedIOException) transportFailure.value = true
                }
            }
        }
        .addInterceptor(SingleAttemptBodyInterceptor)
        .build()

    private val retrofit = Retrofit.Builder()
        .baseUrl(this.baseUrl)
        .client(httpClient)
        .addConverterFactory(wireJson.asConverterFactory("application/json".toMediaType()))
        .build()

    val sessionApi: SessionApi = retrofit.create(SessionApi::class.java)
    val deviceApi: DeviceApi = retrofit.create(DeviceApi::class.java)
    val cardApi: CardApi = retrofit.create(CardApi::class.java)

    // An HTTP 200 with a captive portal page is not a successful POS response.
    // Keep probe events separate so a failed/cancelled GET cannot restart its own retry loop.
    private val probeApi by lazy {
        val client = httpClient.newBuilder().eventListener(EventListener.NONE)
            .callTimeout(5, TimeUnit.SECONDS).build()
        retrofit.newBuilder().client(client).build().create(CardApi::class.java)
    }

    internal val connectionMonitor = ConnectionMonitor(transportFailure, connectionDiagnostics, ::probeService)

    internal suspend fun probeService(): Boolean = try {
        if (connectionDiagnostics == null) readServiceVersion() else {
            connectionDiagnostics.attempt("SONDEO_WS", { if (it) "OK" else "RESPUESTA_INVALIDA" }, ::readServiceVersion)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    private suspend fun readServiceVersion(): Boolean = probeApi.getVersion().any { it.isNotBlank() }

    internal companion object {
        val wireJson = Json { ignoreUnknownKeys = true }
    }
}

internal fun isTemporaryHttpFailure(code: Int): Boolean = code == 408 || code in 500..599

/** Accept the service root or its documented POSLogin URL; never retain URL credentials. */
internal fun normalizePosBaseUrl(value: String): HttpUrl {
    val trimmed = value.trim()
    val uri = try {
        URI(trimmed)
    } catch (exception: URISyntaxException) {
        throw IllegalArgumentException("La dirección del servicio no es una URL válida.")
    }
    require(uri.scheme.equals("http", ignoreCase = true) || uri.scheme.equals("https", ignoreCase = true)) {
        "La dirección del servicio debe utilizar HTTP o HTTPS."
    }
    require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
        "La dirección del servicio no debe incluir credenciales, parámetros ni fragmentos."
    }
    val parsed = trimmed.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("La dirección del servicio no es una URL HTTP válida.")
    val path = parsed.encodedPath.trimEnd('/').removeSuffix("/api/WSLogin/POSLogin")
    return parsed.newBuilder().encodedPath("$path/").build()
}
