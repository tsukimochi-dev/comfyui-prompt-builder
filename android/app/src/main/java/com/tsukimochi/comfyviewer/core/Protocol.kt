package com.tsukimochi.comfyviewer.core

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.time.Instant

/** ComfyUI の出力画像の参照（/view?filename=&subfolder=&type= で取れる） */
data class ImageRef(val filename: String, val subfolder: String, val type: String) {
    val key: String get() = "$type/$subfolder/$filename"
}

object ImageKeys {
    /**
     * キャッシュのキー。ComfyUI が同じファイル名を使い回しても（PCの出力フォルダを消した後など）
     * prompt_id が違えば別の画像として扱う。
     */
    fun key(source: String, promptId: String?, ref: ImageRef): String = "$source:${promptId ?: "-"}:${ref.key}"

    /** 端末内のファイル名のもと（キーの SHA-1） */
    fun localBase(key: String): String =
        java.security.MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** /history の1件ぶん */
data class HistoryEntry(
    val promptId: String,
    val number: Double,
    /** ミリ秒。extra_data.create_time → execution_start のtimestamp → null の順で決める */
    val timestampMs: Long?,
    val params: GenParams?,
    val graph: JSONObject?,
    val images: List<ImageRef>,
    val statusStr: String?,
    val completed: Boolean,
) {
    /** もう変化しない（成功 or エラーで終わった）履歴 */
    val finished: Boolean get() = completed || statusStr == "error" || statusStr == "success"
}

object HistoryParser {
    /** GET /history または /history/{id} のレスポンス全体をパース */
    fun parse(json: JSONObject): List<HistoryEntry> =
        json.keys().asSequence().mapNotNull { pid -> json.optJSONObject(pid)?.let { parseEntry(pid, it) } }
            .sortedWith(compareByDescending<HistoryEntry> { it.timestampMs ?: 0 }.thenByDescending { it.number })
            .toList()

    fun parseEntry(promptId: String, e: JSONObject, includeTemp: Boolean = false): HistoryEntry {
        val promptArr = e.optJSONArray("prompt")
        val number = promptArr?.optDouble(0, 0.0) ?: 0.0
        val graph = promptArr?.optJSONObject(2)
        val extra = promptArr?.optJSONObject(3)
        val status = e.optJSONObject("status")

        var ts: Long? = extra?.optLong("create_time", 0)?.takeIf { it > 0 }
        if (ts == null) {
            val msgs = status?.optJSONArray("messages")
            if (msgs != null) for (i in 0 until msgs.length()) {
                val m = msgs.optJSONArray(i) ?: continue
                if (m.optString(0) == "execution_start") {
                    ts = m.optJSONObject(1)?.optLong("timestamp", 0)?.takeIf { it > 0 }
                    break
                }
            }
        }

        val params = graph?.let { runCatching { Workflow.extractParams(it) }.getOrNull() }

        val images = ArrayList<ImageRef>()
        val outputs = e.optJSONObject("outputs")
        if (outputs != null) {
            val nodeIds = outputs.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
            for (nid in nodeIds) {
                val arr = outputs.optJSONObject(nid)?.optJSONArray("images") ?: continue
                for (i in 0 until arr.length()) {
                    val im = arr.optJSONObject(i) ?: continue
                    val type = im.optString("type", "output")
                    if (type != "output" && !(includeTemp && type == "temp")) continue // temp（プレビュー）は保存対象外（サムネ作りだけ使う）
                    val fn = im.optString("filename", "")
                    if (fn.isEmpty()) continue
                    images += ImageRef(fn, im.optString("subfolder", ""), type)
                }
            }
        }
        return HistoryEntry(
            promptId = promptId,
            number = number,
            timestampMs = ts,
            params = params,
            graph = graph,
            images = images,
            statusStr = status?.optStringOrNull("status_str"),
            completed = status?.optBoolean("completed", false) ?: false,
        )
    }

    private val DATE_RE = Regex("^(\\d{4}-\\d{2}-\\d{2})")

    /** 日付グループのキー。subfolder の先頭が日付ならそれ、なければ履歴の時刻(JST)、なければ取得時刻 */
    fun dateKey(ref: ImageRef, timestampMs: Long?, fallback: Instant): String {
        DATE_RE.find(ref.subfolder)?.let { return it.groupValues[1] }
        val t = timestampMs?.let { Instant.ofEpochMilli(it) } ?: fallback
        return Workflow.jstDate(t)
    }
}

/** WebSocket のバイナリフレーム（プレビュー画像） */
data class PreviewFrame(val mime: String, val image: ByteArray, val promptId: String? = null, val nodeId: String? = null)

object PreviewParser {
    const val PREVIEW_IMAGE = 1
    const val UNENCODED_PREVIEW_IMAGE = 2
    const val TEXT = 3
    const val PREVIEW_IMAGE_WITH_METADATA = 4

    /**
     * ComfyUI server.py の形式:
     *  - [event=1 (u32 BE)][format (u32 BE) 1=JPEG 2=PNG][画像バイト]
     *  - [event=4 (u32 BE)][metaLen (u32 BE)][meta JSON][画像バイト]
     */
    fun parse(bytes: ByteArray): PreviewFrame? {
        if (bytes.size < 8) return null
        val bb = ByteBuffer.wrap(bytes) // big endian がデフォルト
        return when (bb.int) {
            PREVIEW_IMAGE -> {
                val fmt = bb.int
                val mime = if (fmt == 2) "image/png" else "image/jpeg"
                PreviewFrame(mime, bytes.copyOfRange(8, bytes.size))
            }
            PREVIEW_IMAGE_WITH_METADATA -> {
                val metaLen = bb.int
                if (metaLen < 0 || 8 + metaLen > bytes.size) return null
                val meta = runCatching { JSONObject(String(bytes, 8, metaLen, Charsets.UTF_8)) }.getOrNull()
                PreviewFrame(
                    meta?.optString("image_type", "image/jpeg") ?: "image/jpeg",
                    bytes.copyOfRange(8 + metaLen, bytes.size),
                    meta?.optStringOrNull("prompt_id"),
                    meta?.optStringOrNull("node_id"),
                )
            }
            else -> null
        }
    }
}

/** WebSocket のテキストメッセージ */
sealed class ComfyEvent {
    open val promptId: String? = null
    data class Status(val queueRemaining: Int) : ComfyEvent()
    data class ExecutionStart(override val promptId: String?) : ComfyEvent()
    data class Cached(override val promptId: String?, val nodes: List<String>) : ComfyEvent()
    /** node == null は「このプロンプトの実行がおわった」 */
    data class Executing(override val promptId: String?, val node: String?) : ComfyEvent()
    data class Progress(override val promptId: String?, val value: Int, val max: Int, val node: String?) : ComfyEvent()
    data class Executed(override val promptId: String?, val node: String?, val images: List<ImageRef>) : ComfyEvent()
    data class Success(override val promptId: String?) : ComfyEvent()
    data class Error(override val promptId: String?, val nodeId: String?, val nodeType: String?, val message: String) : ComfyEvent()
    data class Interrupted(override val promptId: String?) : ComfyEvent()
    data class Other(val type: String) : ComfyEvent()

    companion object {
        fun parse(text: String): ComfyEvent? {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
            val type = o.optString("type")
            val d = o.optJSONObject("data") ?: JSONObject()
            val pid = d.optStringOrNull("prompt_id")
            return when (type) {
                "status" -> Status(d.optJSONObject("status")?.optJSONObject("exec_info")?.optInt("queue_remaining", 0) ?: 0)
                "execution_start" -> ExecutionStart(pid)
                "execution_cached" -> Cached(pid, d.optJSONArray("nodes").strings())
                "executing" -> Executing(pid, d.optStringOrNull("node"))
                "progress" -> Progress(pid, d.optInt("value"), d.optInt("max"), d.optStringOrNull("node"))
                "executed" -> {
                    val arr = d.optJSONObject("output")?.optJSONArray("images")
                    val imgs = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
                        arr!!.optJSONObject(i)?.let { ImageRef(it.optString("filename"), it.optString("subfolder"), it.optString("type", "output")) }
                    }
                    Executed(pid, d.optStringOrNull("node"), imgs)
                }
                "execution_success" -> Success(pid)
                "execution_error" -> Error(
                    pid, d.optStringOrNull("node_id"), d.optStringOrNull("node_type"),
                    d.optString("exception_message", "不明なエラー").trim(),
                )
                "execution_interrupted" -> Interrupted(pid)
                else -> Other(type)
            }
        }

        private fun JSONArray?.strings(): List<String> =
            if (this == null) emptyList() else (0 until length()).map { opt(it).toString() }
    }
}

/** /object_info/{class} の COMBO 入力の選択肢を取り出す（旧形式 [[...], {}] と新形式 ["COMBO", {options:[...]}] の両対応） */
object ObjectInfo {
    fun comboOptions(objectInfo: JSONObject, nodeClass: String, input: String): List<String> {
        val node = objectInfo.optJSONObject(nodeClass) ?: return emptyList()
        val inp = node.optJSONObject("input") ?: return emptyList()
        val spec = inp.optJSONObject("required")?.optJSONArray(input)
            ?: inp.optJSONObject("optional")?.optJSONArray(input) ?: return emptyList()
        val first = spec.opt(0)
        val arr: JSONArray? = when {
            first is JSONArray -> first
            first == "COMBO" -> spec.optJSONObject(1)?.optJSONArray("options")
            else -> null
        }
        return (0 until (arr?.length() ?: 0)).map { arr!!.opt(it).toString() }
    }
}

/**
 * 履歴の差分取得。/history?max_items=N で新しい方から少しだけ取り、
 * 取り込み済み(prompt_id を覚えている)のものに当たるまで N を広げていく。
 * 毎回 /history 全部を落とさないのでモバイル通信が軽い。
 */
object IncrementalHistory {
    data class Result(val newEntries: List<HistoryEntry>, val requests: Int, val lastPageSize: Int)

    suspend fun fetchNew(
        fetch: suspend (maxItems: Int) -> JSONObject,
        isSeen: (String) -> Boolean,
        firstPage: Int = 24,
        maxItems: Int = 6144,
    ): Result {
        var n = firstPage
        var requests = 0
        while (true) {
            val entries = HistoryParser.parse(fetch(n)); requests++
            val reachedEnd = entries.size < n          // 履歴を全部もらった
            val hitSeen = entries.any { isSeen(it.promptId) } // 前回の続きまで届いた
            if (reachedEnd || hitSeen || n >= maxItems) {
                return Result(entries.filter { !isSeen(it.promptId) }, requests, entries.size)
            }
            n = minOf(n * 4, maxItems)
        }
    }
}
