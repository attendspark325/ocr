package ai.scriptum.ocr.core.network

import ai.scriptum.ocr.core.security.SecureStore
import ai.scriptum.ocr.data.prefs.SettingsRepository
import ai.scriptum.ocr.data.remote.dto.ErrorBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

/** Rewrites the placeholder host to the server URL configured in Settings (changeable at runtime). */
@Singleton
class BaseUrlInterceptor @Inject constructor(private val settings: SettingsRepository) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val base = settings.settings.value.apiBaseUrl.toHttpUrlOrNull() ?: return chain.proceed(request)
        if (request.url.host != PLACEHOLDER_HOST) return chain.proceed(request)
        val basePath = base.encodedPath.trimEnd('/')
        val newUrl = request.url.newBuilder()
            .scheme(base.scheme)
            .host(base.host)
            .port(base.port)
            .encodedPath(basePath + request.url.encodedPath)
            .build()
        return chain.proceed(request.newBuilder().url(newUrl).build())
    }

    companion object {
        const val PLACEHOLDER_HOST = "scriptum.invalid"
        const val PLACEHOLDER_BASE = "http://$PLACEHOLDER_HOST/"

        /** Absolute URL for a server-relative path such as "/api/v1/uploads/x.jpg". */
        fun serverUrl(path: String) = if (path.startsWith("http")) path else PLACEHOLDER_BASE + path.trimStart('/')
    }
}

/** Emits when the server rejects our token so the UI can return to sign-in. */
@Singleton
class AuthEvents @Inject constructor() {
    private val _unauthorized = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val unauthorized: SharedFlow<Unit> = _unauthorized.asSharedFlow()
    fun emitUnauthorized() { _unauthorized.tryEmit(Unit) }
}

@Singleton
class AuthInterceptor @Inject constructor(
    private val secureStore: SecureStore,
    private val authEvents: AuthEvents,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = secureStore.token
        val req = chain.request().let { r ->
            if (token != null && r.header("Authorization") == null) {
                r.newBuilder().header("Authorization", "Bearer $token").build()
            } else r
        }
        val response = chain.proceed(req)
        val path = req.url.encodedPath
        if (response.code == 401 && token != null && !path.endsWith("/auth/login") && !path.endsWith("/auth/register")) {
            secureStore.clearSession()
            authEvents.emitUnauthorized()
        }
        return response
    }
}

class ApiException(message: String, val code: Int? = null, val isNetwork: Boolean = false) : Exception(message)

private val errorJson = Json { ignoreUnknownKeys = true }

/** Converts transport/HTTP failures into readable messages. Never swallows coroutine cancellation. */
fun Throwable.toApiException(): ApiException = when (this) {
    is ApiException -> this
    is HttpException -> {
        val body = runCatching { response()?.errorBody()?.string() }.getOrNull()
        val serverMsg = body?.let { runCatching { errorJson.decodeFromString(ErrorBody.serializer(), it).error }.getOrNull() }
        val msg = serverMsg ?: when (code()) {
            401 -> "Your session has expired. Please sign in again."
            402 -> "Monthly page quota reached. Upgrade your plan."
            403 -> "You don't have permission to do that."
            404 -> "Not found on the server."
            413 -> "File is too large for the server (30 MB limit)."
            429 -> "Too many requests. Please wait a moment."
            in 500..599 -> "The OCR server had a problem (${code()}). Please retry."
            else -> "Request failed (${code()})."
        }
        ApiException(msg, code())
    }
    is UnknownHostException -> ApiException("Can't reach the server. Check your internet connection or server address in Settings.", isNetwork = true)
    is SocketTimeoutException -> ApiException("The server took too long to respond. It may still be processing; check History.", isNetwork = true)
    is IOException -> ApiException("Network error: ${message ?: "connection failed"}", isNetwork = true)
    else -> ApiException(message ?: "Unexpected error")
}

suspend fun <T> apiCall(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    Result.failure(e.toApiException())
}
