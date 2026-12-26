package dev.thathunky.meteora.ytm

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.thathunky.meteora.di.AppScope
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source

/**
 * Uploads a music file of the owner's to their account, as the web player does: ask for an address,
 * then send the file there. Only ever started by the owner picking a file.
 */
@Singleton
class MusicUploader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth: YtmAuthProvider,
    okHttp: OkHttpClient,
    @AppScope private val scope: CoroutineScope,
) {
    sealed interface State {
        data object Idle : State
        data class Sending(val name: String) : State
        /** YouTube takes some minutes to show it in the library. */
        data class Done(val name: String) : State
        data class Failed(val reason: Reason) : State
    }

    enum class Reason { SignedOut, Format, TooBig, Refused }

    private val http = okHttp.newBuilder().connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .readTimeout(2, TimeUnit.MINUTES).writeTimeout(1, TimeUnit.MINUTES)
        // A redirect would carry the hand-set Cookie header to wherever it points.
        .followRedirects(false).followSslRedirects(false).build()

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    fun upload(file: Uri) {
        if (_state.value is State.Sending) return
        _state.value = State.Sending("")
        scope.launch { _state.value = runCatching { send(file) }.getOrElse { State.Failed(Reason.Refused) } }
    }

    private suspend fun send(file: Uri): State = withContext(Dispatchers.IO) {
        val (name, size) = context.contentResolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) to c.getLong(1) else null } ?: return@withContext State.Failed(Reason.Refused)
        check(name, size)?.let { return@withContext State.Failed(it) }
        val headers = auth.headers() ?: return@withContext State.Failed(Reason.SignedOut)
        _state.value = State.Sending(name)
        fun request(url: String) = Request.Builder().url(url).apply {
            headers.forEach { (k, v) -> header(k, v) }
            header("Origin", YtmClient.ORIGIN)
            header("User-Agent", YtmClient.USER_AGENT)
        }
        val form = "application/x-www-form-urlencoded;charset=utf-8".toMediaType()
        val start = request(START)
            .header("X-Goog-Upload-Command", "start").header("X-Goog-Upload-Protocol", "resumable")
            .header("X-Goog-Upload-Header-Content-Length", size.toString())
            .post(("filename=" + URLEncoder.encode(name, "UTF-8")).toRequestBody(form)).build()
        val target = http.newCall(start).execute().use { r -> r.header("X-Goog-Upload-URL").takeIf { r.isSuccessful } }
        // The cookies go along, so only to YouTube.
        if (target == null || !isUploadUrl(target)) return@withContext State.Failed(Reason.Refused)
        val body = object : RequestBody() {
            override fun contentType() = form
            override fun contentLength() = size
            override fun writeTo(sink: BufferedSink) {
                context.contentResolver.openInputStream(file)?.use { sink.writeAll(it.source()) }
            }
        }
        val put = request(target).header("X-Goog-Upload-Command", "upload, finalize").header("X-Goog-Upload-Offset", "0").post(body).build()
        http.newCall(put).execute().use { if (it.isSuccessful) State.Done(name) else State.Failed(Reason.Refused) }
    }

    companion object {
        private const val START = "https://upload.youtube.com/upload/usermusic/http?authuser=0"
        /** What YouTube Music says it takes. */
        val FORMATS = setOf("mp3", "m4a", "wma", "flac", "ogg")
        const val MAX_BYTES = 300L * 1024 * 1024

        fun check(name: String, size: Long): Reason? = when {
            name.substringAfterLast('.', "").lowercase() !in FORMATS -> Reason.Format
            size <= 0 || size > MAX_BYTES -> Reason.TooBig
            else -> null
        }

        fun isUploadUrl(url: String): Boolean {
            val u = runCatching { URI(url.substringBefore('?')) }.getOrNull() ?: return false
            return u.scheme == "https" && u.userInfo == null && u.host == "upload.youtube.com"
        }
    }
}
