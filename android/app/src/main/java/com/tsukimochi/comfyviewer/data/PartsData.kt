package com.tsukimochi.comfyviewer.data

import android.content.Context
import com.tsukimochi.comfyviewer.core.PartCategory
import com.tsukimochi.comfyviewer.core.PartEdits
import com.tsukimochi.comfyviewer.core.PromptParts
import com.tsukimochi.comfyviewer.core.StyleMod
import com.tsukimochi.comfyviewer.core.ThumbStyle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/** 部品テンプレート（部品の一覧）。同梱の「汎用」＋自分で読み込んだ JSON */
data class PartTemplate(val id: String, val name: String, val builtin: Boolean, val partCount: Int = 0, val importedAt: Long = 0)

/** 部品えらびの途中経過（自動保存して、次に開いたときに戻す） */
data class PartsSession(
    val selected: Set<String>,
    val disabled: Set<String> = emptySet(),
    val styles: Map<String, StyleMod> = emptyMap(),
    val freeText: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("selected", JSONArray(selected.toList()))
        put("disabled", JSONArray(disabled.toList()))
        put("styles", JSONObject().apply { styles.forEach { (k, v) -> put(k, v.toJson()) } })
        put("freeText", freeText)
    }

    companion object {
        fun fromJson(o: JSONObject): PartsSession {
            fun set(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
            val st = o.optJSONObject("styles")
            val styles = st?.keys()?.asSequence()?.mapNotNull { k -> StyleMod.fromJson(st.optJSONObject(k))?.let { k to it } }?.toMap() ?: emptyMap()
            return PartsSession(set("selected"), set("disabled"), styles, o.optString("freeText", ""))
        }
    }
}

/**
 * テンプレート・自分の修正・途中経過の保存場所（全部 noBackupFilesDir の中だけ）。
 * - 同梱: assets/prompt_parts.json（自分の修正は v2 と同じ prompt_parts_user.json）
 * - 読み込んだもの: part_templates/<id>.json と <id>.meta.json、修正は part_templates/<id>.edits.json
 */
class TemplateRepo(private val context: Context, private val root: File = context.noBackupFilesDir) {
    private val dir = File(root, "part_templates").apply { mkdirs() }

    val bundled: List<PartCategory> by lazy {
        PromptParts.parse(JSONObject(context.assets.open("prompt_parts.json").bufferedReader().use { it.readText() }))
    }

    fun list(): List<PartTemplate> {
        val mine = dir.listFiles { f -> f.name.endsWith(".meta.json") }.orEmpty().mapNotNull { f ->
            runCatching {
                val o = JSONObject(f.readText())
                PartTemplate(o.getString("id"), o.optString("name", "読み込んだ部品"), false, o.optInt("count"), o.optLong("importedAt"))
            }.getOrNull()
        }.sortedBy { it.importedAt }
        return listOf(PartTemplate(BUILTIN, "汎用（同梱）", true, bundled.sumOf { it.allParts.size })) + mine
    }

    fun load(id: String): List<PartCategory> {
        if (id == BUILTIN) return bundled
        val f = File(dir, "${safe(id)}.json")
        return runCatching { PromptParts.parseText(f.readText()) }.getOrElse { bundled }
    }

    /** JSON（merged.json 形式 / Windows 版の書き出し）を取り込む。中身を確かめてからアプリの中にコピーする */
    fun import(text: String, displayName: String): PartTemplate {
        val cats = PromptParts.parseText(text) // 壊れていたらここで例外
        val id = "t" + System.currentTimeMillis().toString(36)
        File(dir, "$id.json").writeText(text)
        val name = displayName.substringBeforeLast('.').ifBlank { "読み込んだ部品" }.take(40)
        val t = PartTemplate(id, name, false, cats.sumOf { it.allParts.size }, System.currentTimeMillis())
        File(dir, "$id.meta.json").writeText(JSONObject().put("id", id).put("name", t.name).put("count", t.partCount).put("importedAt", t.importedAt).toString())
        return t
    }

    fun delete(id: String) {
        if (id == BUILTIN) return
        listOf(".json", ".meta.json", ".edits.json", ".session.json").forEach { File(dir, safe(id) + it).delete() }
    }

    private fun editsFile(id: String) = if (id == BUILTIN) File(root, "prompt_parts_user.json") else File(dir, "${safe(id)}.edits.json")
    private fun sessionFile(id: String) = if (id == BUILTIN) File(root, "parts_session.json") else File(dir, "${safe(id)}.session.json")

    fun loadEdits(id: String): PartEdits = runCatching { PartEdits.fromJson(JSONObject(editsFile(id).readText())) }.getOrDefault(PartEdits())
    fun saveEdits(id: String, e: PartEdits) = atomicWrite(editsFile(id), e.toJson().toString())

    fun loadSession(id: String): PartsSession? = runCatching { PartsSession.fromJson(JSONObject(sessionFile(id).readText())) }.getOrNull()
    fun saveSession(id: String, s: PartsSession) = atomicWrite(sessionFile(id), s.toJson().toString())

    private fun atomicWrite(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    companion object { const val BUILTIN = "builtin:general" }
}

/**
 * 部品のサムネ（アプリの中だけ・ギャラリーには出ない）。
 * Windows 版と同じ並び: part_thumbs/<部品の日本語>.jpg（人物）・part_thumbs/mannequin/・part_thumbs/item/。
 * ファイル名は Windows 版 storage.ts の sanitizeThumbKey と同じ（\ / : * ? " < > | を _ に）。
 */
class PartThumbs(root: File) {
    val dir = File(root, "part_thumbs")
    private val index = HashMap<ThumbStyle, MutableSet<String>>()

    init { ThumbStyle.entries.forEach { styleDir(it); index[it] = scan(it) } }

    fun styleDir(s: ThumbStyle): File = (if (s.folder.isEmpty()) dir else File(dir, s.folder)).apply {
        mkdirs(); File(this, ".nomedia").let { if (!it.exists()) it.createNewFile() }
    }

    private fun scan(s: ThumbStyle): MutableSet<String> =
        styleDir(s).listFiles { f -> f.isFile && f.name.endsWith(".jpg") }.orEmpty().map { it.name.removeSuffix(".jpg") }.toMutableSet()

    fun has(s: ThumbStyle, ja: String): Boolean = index[s]?.contains(key(ja)) == true
    fun file(s: ThumbStyle, ja: String): File = File(styleDir(s), key(ja) + ".jpg")

    /** そのスタイルのサムネ。無ければ他のスタイルにフォールバック */
    fun resolve(ja: String, preferred: ThumbStyle): Pair<File, ThumbStyle>? =
        preferred.fallbackOrder.firstOrNull { has(it, ja) }?.let { file(it, ja) to it }

    fun count(s: ThumbStyle): Int = index[s]?.size ?: 0
    fun total(): Int = ThumbStyle.entries.sumOf { count(it) }
    fun bytes(): Long = ThumbStyle.entries.sumOf { s -> styleDir(s).listFiles { f -> f.name.endsWith(".jpg") }.orEmpty().sumOf { it.length() } }

    /** 画像ファイルを小さな JPEG（長辺 MAX）にしてサムネとして保存 */
    @Synchronized
    fun saveFrom(s: ThumbStyle, keyName: String, src: File): Boolean {
        val k = keyName.trim().let { sanitize(it) }
        if (k.isEmpty()) return false
        val dest = File(styleDir(s), "$k.jpg")
        val ok = Thumbs.fromFile(src, dest, MAX)
        if (ok) index.getOrPut(s) { HashSet() } += k
        return ok
    }

    fun saveForPart(s: ThumbStyle, ja: String, src: File) = saveFrom(s, ja, src)

    @Synchronized
    fun delete(s: ThumbStyle, ja: String) {
        val k = key(ja)
        File(styleDir(s), "$k.jpg").delete(); index[s]?.remove(k)
    }

    @Synchronized
    fun clearAll() {
        ThumbStyle.entries.forEach { s -> styleDir(s).listFiles { f -> f.name.endsWith(".jpg") }.orEmpty().forEach { it.delete() }; index[s] = HashSet() }
    }

    data class ImportResult(val imported: Map<ThumbStyle, Int>, val skipped: Int) {
        val total: Int get() = imported.values.sum()
    }

    /**
     * 1ファイル取り込み。path は zip 内のパスやフォルダからの相対パス（例 "thumbs/mannequin/白Tシャツ.jpg"）。
     * パスは名前を決めるのにだけ使い、ファイルはアプリの中の決まった場所にしか書かない（zip slip 対策）。
     */
    fun importOne(path: String, input: InputStream, tmpDir: File): ThumbStyle? {
        val norm = path.replace('\\', '/').trim('/')
        val segs = norm.split('/').filter { it.isNotEmpty() }
        val fileName = segs.lastOrNull() ?: return null
        if (fileName.startsWith(".") || segs.any { it == "__MACOSX" }) return null
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("jpg", "jpeg", "png", "webp")) return null
        val parents = segs.dropLast(1).map { it.lowercase() }
        val style = when {
            "mannequin" in parents -> ThumbStyle.MANNEQUIN
            "item" in parents -> ThumbStyle.ITEM
            else -> ThumbStyle.PERSON
        }
        val name = fileName.substringBeforeLast('.')
        val tmp = File(tmpDir, "thumb_import_${System.nanoTime()}.$ext")
        try {
            var size = 0L
            tmp.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    size += n; if (size > MAX_IMPORT_BYTES) return null
                    out.write(buf, 0, n)
                }
            }
            return if (saveFrom(style, name, tmp)) style else null
        } finally { tmp.delete() }
    }

    /** zip を取り込む。Windows の「圧縮フォルダー」は日本語名が Shift_JIS のことがあるので、だめなら MS932 で読み直す */
    fun importZip(open: () -> InputStream, tmpDir: File): ImportResult {
        for (cs in listOf(Charsets.UTF_8, runCatching { Charset.forName("MS932") }.getOrNull())) {
            if (cs == null) continue
            try { return importZipWith(open, tmpDir, cs) } catch (e: IllegalArgumentException) { /* 文字化け → 次の文字コード */ }
        }
        throw IllegalArgumentException("zip のファイル名が読めなかったよ")
    }

    private fun importZipWith(open: () -> InputStream, tmpDir: File, cs: Charset): ImportResult {
        val counts = HashMap<ThumbStyle, Int>(); var skipped = 0
        open().use { raw ->
            ZipInputStream(raw.buffered(), cs).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    if (e.isDirectory) continue
                    val st = importOne(e.name, zin, tmpDir)
                    if (st != null) counts[st] = (counts[st] ?: 0) + 1 else skipped++
                }
            }
        }
        return ImportResult(counts, skipped)
    }

    companion object {
        const val MAX = 320
        const val MAX_IMPORT_BYTES = 8L * 1024 * 1024
        fun sanitize(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        fun key(ja: String) = sanitize(ja.trim())
    }
}
