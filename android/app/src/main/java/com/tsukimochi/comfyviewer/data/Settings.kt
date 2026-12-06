package com.tsukimochi.comfyviewer.data

import android.content.Context
import com.tsukimochi.comfyviewer.core.Workflow
import com.tsukimochi.comfyviewer.core.WorkflowMapping
import org.json.JSONObject
import java.io.File

class Settings(context: Context) {
    val prefs: android.content.SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString("server_url", ComfyClient.DEFAULT_URL) ?: ComfyClient.DEFAULT_URL
        set(v) = prefs.edit().putString("server_url", v).apply()

    var secureScreen: Boolean
        get() = prefs.getBoolean("secure_screen", false)
        set(v) = prefs.edit().putBoolean("secure_screen", v).apply()

    var lastForm: String?
        get() = prefs.getString("last_form", null)
        set(v) = prefs.edit().putString("last_form", v).apply()

    /** 生成中の途中経過プレビュー（オフでモバイル通信を節約） */
    var livePreview: Boolean
        get() = prefs.getBoolean("live_preview", true)
        set(v) = prefs.edit().putBoolean("live_preview", v).apply()

    /** 自分で生成した画像はすぐ原寸で保存する（オフなら履歴の画像と同じくサムネだけ、開いたときに原寸） */
    var autoFullForGenerated: Boolean
        get() = prefs.getBoolean("auto_full_generated", true)
        set(v) = prefs.edit().putBoolean("auto_full_generated", v).apply()

    /** 翻訳モデルのダウンロードは Wi-Fi のときだけ */
    var translateWifiOnly: Boolean
        get() = prefs.getBoolean("translate_wifi_only", true)
        set(v) = prefs.edit().putBoolean("translate_wifi_only", v).apply()

    /** プロンプト部品の選択（部品IDのリスト）。null はまだ一度も触っていない */
    var partSelection: Set<String>?
        get() = prefs.getString("part_selection", null)?.let { s ->
            runCatching { org.json.JSONArray(s).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }.getOrNull()
        }
        set(v) = prefs.edit().putString("part_selection", v?.let { org.json.JSONArray(it.toList()).toString() }).apply()

    var lastSyncAt: Long
        get() = prefs.getLong("last_sync_at", 0)
        set(v) = prefs.edit().putLong("last_sync_at", v).apply()
}

/** 記憶欄（プロンプト＋ネガティブを5つまで） */
data class PromptSlot(val prompt: String, val negative: String, val savedAt: Long, val note: String = "") {
    fun toJson() = JSONObject().put("prompt", prompt).put("negative", negative).put("savedAt", savedAt).put("note", note)
    companion object {
        fun fromJson(o: JSONObject?): PromptSlot? = o?.let {
            PromptSlot(it.optString("prompt"), it.optString("negative"), it.optLong("savedAt"), it.optString("note"))
        }
    }
}

class PromptSlots(context: Context) {
    private val file = File(context.noBackupFilesDir, "prompt_slots.json")

    fun load(): List<PromptSlot?> = runCatching {
        val a = org.json.JSONArray(file.readText())
        (0 until COUNT).map { i -> if (i < a.length() && !a.isNull(i)) PromptSlot.fromJson(a.optJSONObject(i)) else null }
    }.getOrDefault(List(COUNT) { null })

    fun save(list: List<PromptSlot?>) {
        val a = org.json.JSONArray()
        list.take(COUNT).forEach { a.put(it?.toJson() ?: JSONObject.NULL) }
        file.writeText(a.toString())
    }

    companion object { const val COUNT = 5 }
}

/** 生成に使うAPI形式ワークフロー（同梱テンプレート or インポートしたもの）と差し込み先の対応表 */
class WorkflowRepo(private val context: Context) {
    private val dir = File(context.noBackupFilesDir, "workflow").apply { mkdirs() }
    private val customGraph = File(dir, "custom_api.json")
    private val customMapping = File(dir, "custom_mapping.json")
    private val customName = File(dir, "custom_name.txt")

    data class Loaded(val graph: JSONObject, val mapping: WorkflowMapping, val name: String, val isCustom: Boolean)

    fun load(): Loaded {
        if (customGraph.exists() && customMapping.exists()) {
            runCatching {
                return Loaded(
                    JSONObject(customGraph.readText()),
                    WorkflowMapping.fromJson(JSONObject(customMapping.readText())),
                    customName.takeIf { it.exists() }?.readText() ?: "インポートしたワークフロー",
                    true,
                )
            }
        }
        return bundled()
    }

    fun bundled(): Loaded {
        val g = JSONObject(context.assets.open("workflow_txt2img_api.json").bufferedReader().readText())
        val m = WorkflowMapping.fromJson(JSONObject(context.assets.open("workflow_mapping.json").bufferedReader().readText()))
        return Loaded(g, m, "標準 txt2img（同梱）", false)
    }

    /** API形式JSONを取り込み、対応表を自動検出して保存 */
    fun import(json: String, name: String): Loaded {
        val g = JSONObject(json)
        Workflow.validateApiFormat(g)
        val m = Workflow.detectMapping(g)
        if (m.positive == null) throw IllegalArgumentException("プロンプトを入れるノード(CLIPTextEncode)が見つからなかったよ")
        if (m.save.isEmpty()) throw IllegalArgumentException("SaveImage ノードが見つからなかったよ（保存しないワークフローは使えない）")
        customGraph.writeText(g.toString(2))
        customMapping.writeText(m.toJson().toString(2))
        customName.writeText(name)
        return Loaded(g, m, name, true)
    }

    fun resetToBundled() {
        customGraph.delete(); customMapping.delete(); customName.delete()
    }
}
