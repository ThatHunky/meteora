package dev.thathunky.meteora.companion.pear

import dev.thathunky.meteora.companion.CompanionException
import dev.thathunky.meteora.companion.CompanionJson
import dev.thathunky.meteora.companion.Endpoint
import dev.thathunky.meteora.companion.HostNotAllowedException
import dev.thathunky.meteora.companion.HostPolicy
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

sealed interface PearEvent {
    data class Message(val message: PearMessage) : PearEvent
    /** The token is no longer allowed on the PC. */
    data object Unauthorized : PearEvent
    data class Closed(val reason: String) : PearEvent
}

/** The `api-server` plugin of pear-desktop ("YouTube Music" by th-ch). See docs/pear-desktop-plan.md. */
class PearClient(private val http: HttpClient, private val okHttp: OkHttpClient) {

    /** Whether pear-desktop answers there. Its API description is the one page it gives without a token. */
    suspend fun isThere(endpoint: Endpoint, timeoutMs: Long = 2_000): Boolean =
        runCatching { call(endpoint, null, HttpMethod.Get, "/doc", timeoutMs = timeoutMs).contains("/auth/{id}") }.getOrDefault(false)

    /**
     * Waits until someone presses Allow or Deny on the PC. [id] gets further tokens without a
     * question once allowed, so it must be random and is not kept.
     */
    suspend fun requestToken(endpoint: Endpoint, id: String): String {
        val answer = try {
            call(endpoint, null, HttpMethod.Post, "/auth/$id", timeoutMs = 120_000)
        } catch (e: CompanionException) {
            if (e.httpStatus == 403) throw CompanionException(403, "AUTHORIZATION_DENIED", null) else throw e
        }
        return (CompanionJson.parseToJsonElement(answer).jsonObject["accessToken"] as? JsonPrimitive)?.contentOrNull
            ?: throw CompanionException(200, "NO_TOKEN", null)
    }

    /** The queue as YouTube Music's own renderers, or null when there is none. */
    suspend fun queue(endpoint: Endpoint, token: String): JsonElement? =
        call(endpoint, token, HttpMethod.Get, "$API/queue").ifBlank { null }?.let(CompanionJson::parseToJsonElement)?.takeIf { it !is JsonNull }

    suspend fun like(endpoint: Endpoint, token: String): String? = field(endpoint, token, "like-state", "state")

    suspend fun repeat(endpoint: Endpoint, token: String): String? = field(endpoint, token, "repeat-mode", "mode")

    suspend fun shuffled(endpoint: Endpoint, token: String): Boolean = field(endpoint, token, "shuffle", "state") == "true"

    private suspend fun field(endpoint: Endpoint, token: String, path: String, name: String): String? =
        ((CompanionJson.parseToJsonElement(call(endpoint, token, HttpMethod.Get, "$API/$path")) as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull

    suspend fun post(endpoint: Endpoint, token: String, path: String, body: JsonObject? = null) {
        call(endpoint, token, HttpMethod.Post, "$API/$path", body)
    }

    suspend fun add(endpoint: Endpoint, token: String, videoId: String, next: Boolean) =
        post(endpoint, token, "queue", buildJsonObject {
            put("videoId", videoId)
            put("insertPosition", if (next) "INSERT_AFTER_CURRENT_VIDEO" else "INSERT_AT_END")
        })

    suspend fun jump(endpoint: Endpoint, token: String, index: Int) {
        call(endpoint, token, HttpMethod.Patch, "$API/queue", buildJsonObject { put("index", index) })
    }

    suspend fun move(endpoint: Endpoint, token: String, from: Int, to: Int) {
        call(endpoint, token, HttpMethod.Patch, "$API/queue/$from", buildJsonObject { put("toIndex", to) })
    }

    suspend fun remove(endpoint: Endpoint, token: String, index: Int) {
        call(endpoint, token, HttpMethod.Delete, "$API/queue/$index")
    }

    suspend fun clear(endpoint: Endpoint, token: String) {
        call(endpoint, token, HttpMethod.Delete, "$API/queue")
    }

    /** What the player reports, until it goes away. Ends after [PearEvent.Closed] or [PearEvent.Unauthorized]. */
    fun events(endpoint: Endpoint, token: String): Flow<PearEvent> {
        checkHost(endpoint)
        return callbackFlow {
            val request = Request.Builder().url("${endpoint.baseUrl}$API/ws?token=$token").build()
            val socket = okHttp.newWebSocket(request, object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    runCatching { CompanionJson.decodeFromString<PearMessage>(text) }.getOrNull()?.let { trySend(PearEvent.Message(it)) }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    trySend(if (code == POLICY_VIOLATION) PearEvent.Unauthorized else PearEvent.Closed("closed: $code"))
                    close()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    trySend(if (response?.code == 401) PearEvent.Unauthorized else PearEvent.Closed(t.javaClass.simpleName))
                    close()
                }
            })
            awaitClose { socket.cancel() }
        }.buffer(Channel.UNLIMITED)
    }

    private suspend fun call(
        endpoint: Endpoint,
        token: String?,
        method: HttpMethod,
        path: String,
        body: JsonObject? = null,
        timeoutMs: Long = 8_000,
    ): String {
        checkHost(endpoint)
        val res = http.request("${endpoint.baseUrl}$path") {
            this.method = method
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            body?.let {
                contentType(ContentType.Application.Json)
                setBody(it.toString())
            }
            timeout {
                requestTimeoutMillis = timeoutMs
                connectTimeoutMillis = timeoutMs.coerceAtMost(3_000)
            }
        }
        if (!res.status.isSuccess()) throw CompanionException(res.status.value, null, "${method.value} ${path.substringBefore("/auth/")}: HTTP ${res.status.value}")
        return res.bodyAsText()
    }

    private fun checkHost(endpoint: Endpoint) {
        if (!HostPolicy.isAllowed(endpoint.host)) throw HostNotAllowedException(endpoint.host)
    }

    companion object {
        const val DEFAULT_PORT = 26538
        private const val API = "/api/v1"
        private const val POLICY_VIOLATION = 1008
    }
}
