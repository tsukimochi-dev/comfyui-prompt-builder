package com.tsukimochi.comfyviewer.data

import com.tsukimochi.comfyviewer.core.ImageRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** サーバーに届かない（Tailscaleオフ・PCが寝てる・ComfyUIが落ちてる 等） */
class UnreachableException(val detail: String, cause: Throwable? = null) : IOException(detail, cause)

/** ComfyUI がエラーを返した */
class ComfyHttpException(val code: Int, val body: String) : IOException("HTTP $code")

fun Throwable.isUnreachable(): Boolean = this is UnreachableException

/** ユーザー向けの日本語メッセージ */
fun Throwable.userMessage(): String = when (this) {
    is UnreachableException -> "サーバーに届かないよ。スマホのTailscaleをオンにしてね\n（$detail）"
    is ComfyHttpException -> comfyErrorMessage(code, body)
    else -> message ?: toString()
}

private fun comfyErrorMessage(code: Int, body: String): String {
    val o = runCatching { JSONObject(body) }.getOrNull()
    val err = o?.optJSONObject("error")
    val sb = StringBuilder("ComfyUIがエラーを返したよ（HTTP $code）")
    err?.optString("message")?.takeIf { it.isNotBlank() }?.let { sb.append("\n").append(it) }
    err?.optString("details")?.takeIf { it.isNotBlank() }?.let { sb.append("\n").append(it) }
    o?.optJSONObject("node_errors")?.let { ne ->
        for (nid in ne.keys()) {
            val n = ne.optJSONObject(nid) ?: continue
            val errs = n.optJSONArray("errors")
            for (i in 0 until (errs?.length() ?: 0)) {
                val e = errs!!.optJSONObject(i) ?: continue
                sb.append("\n#").append(nid).append(" ").append(n.optString("class_type")).append(": ")
                    .append(e.optString("message")).append(" ").append(e.optString("details"))
            }
        }
    }
    return sb.toString()
}

class ComfyClient(baseUrl: String) : ImageFetcher {
    val base: HttpUrl = normalize(baseUrl) ?: throw IllegalArgumentException("サーバーURLが正しくないよ: $baseUrl")

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private fun url(path: String, query: Map<String, String> = emptyMap()): HttpUrl =
        base.newBuilder().addPathSegments(path.trimStart('/')).apply {
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()

    private suspend fun <T> call(req: Request, read: (okhttp3.Response) -> T): T = withContext(Dispatchers.IO) {
        try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw ComfyHttpException(resp.code, resp.body?.string() ?: "")
                read(resp)
            }
        } catch (e: IOException) {
            throw wrapNetwork(e)
        }
    }

    private suspend fun getJson(path: String, query: Map<String, String> = emptyMap()): JSONObject =
        call(Request.Builder().url(url(path, query)).get().build()) { JSONObject(it.body!!.string()) }

    suspend fun objectInfo(nodeClass: String): JSONObject = getJson("object_info/$nodeClass")

    suspend fun systemStats(): JSONObject = getJson("system_stats")

    /**
     * POST /prompt → prompt_id
     * livePreview=false のときは extra_data.preview_method="none" を付けて、PC側でプレビュー画像を作らない・送らないように頼む
     * （ComfyUI 2025年12月以降の機能。古いComfyUIは無視するので、アプリ側でも受け取ったプレビューは捨てる）
     */
    suspend fun queuePrompt(graph: JSONObject, clientId: String, livePreview: Boolean = true): String {
        val body = JSONObject().put("prompt", graph).put("client_id", clientId)
            .apply { if (!livePreview) put("extra_data", JSONObject().put("preview_method", "none")) }
            .toString()
            .toRequestBody("application/json".toMediaType())
        val resp = call(Request.Builder().url(url("prompt")).post(body).build()) { JSONObject(it.body!!.string()) }
        val ne = resp.optJSONObject("node_errors")
        if (ne != null && ne.length() > 0 && !resp.has("prompt_id")) throw ComfyHttpException(400, resp.toString())
        return resp.optString("prompt_id").ifEmpty { throw ComfyHttpException(200, resp.toString()) }
    }

    suspend fun interrupt(promptId: String?) {
        val body = JSONObject().apply { promptId?.let { put("prompt_id", it) } }.toString()
            .toRequestBody("application/json".toMediaType())
        call(Request.Builder().url(url("interrupt")).post(body).build()) { }
    }

    /** GET /history?max_items=N（新しい方から N 件） */
    suspend fun history(maxItems: Int? = null): JSONObject =
        getJson("history", maxItems?.let { mapOf("max_items" to it.toString()) } ?: emptyMap())

    suspend fun history(promptId: String): JSONObject = getJson("history/$promptId")

    private fun viewUrl(ref: ImageRef, extra: Map<String, String> = emptyMap()) =
        url("view", mapOf("filename" to ref.filename, "subfolder" to ref.subfolder, "type" to ref.type) + extra)

    private suspend fun downloadTo(u: HttpUrl, dest: File) {
        call(Request.Builder().url(u).get().build()) { resp ->
            val tmp = File(dest.parentFile, dest.name + ".part")
            try {
                resp.body!!.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (!tmp.renameTo(dest)) throw IOException("rename failed")
            } finally {
                tmp.delete()
            }
        }
    }

    /** /view から原寸を落として dest に保存（途中で失敗したら消す） */
    override suspend fun download(ref: ImageRef, dest: File) = downloadTo(viewUrl(ref), dest)

    /** 一覧用の軽いプレビュー。ComfyUI の /view?preview=webp;50 は画質を落とした WebP を返す（PNG の 1/10〜1/30 くらい） */
    override suspend fun downloadPreview(ref: ImageRef, dest: File) = downloadTo(viewUrl(ref, mapOf("preview" to "webp;50")), dest)

    /** 原寸のサイズを HEAD で聞く（本体は落とさない） */
    override suspend fun sizeOf(ref: ImageRef): Long? =
        call(Request.Builder().url(viewUrl(ref)).head().build()) { resp ->
            resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
        }

    fun openWebSocket(clientId: String, listener: WebSocketListener): WebSocket {
        val wsUrl = url("ws", mapOf("clientId" to clientId)).toString()
            .replaceFirst("http://", "ws://").replaceFirst("https://", "wss://")
        return http.newWebSocket(Request.Builder().url(wsUrl).build(), listener)
    }

    companion object {
        const val DEFAULT_URL = "http://your-pc.your-tailnet.ts.net:8188"

        fun normalize(raw: String): HttpUrl? {
            var s = raw.trim().trimEnd('/')
            if (s.isEmpty()) return null
            if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
            return s.toHttpUrlOrNull()
        }

        fun wrapNetwork(e: Throwable): Throwable = when (e) {
            is UnreachableException, is ComfyHttpException -> e
            is UnknownHostException -> UnreachableException("名前解決できなかった: ${e.message ?: ""}".trim(), e)
            is ConnectException -> UnreachableException("接続できなかった: ${e.message ?: ""}".trim(), e)
            is NoRouteToHostException -> UnreachableException("経路がない: ${e.message ?: ""}".trim(), e)
            is SocketTimeoutException -> UnreachableException("タイムアウト", e)
            is InterruptedIOException -> UnreachableException("タイムアウト", e)
            is javax.net.ssl.SSLException -> UnreachableException("SSLエラー: ${e.message}", e)
            is IOException -> UnreachableException(e.message ?: e.javaClass.simpleName, e)
            else -> e
        }
    }
}
