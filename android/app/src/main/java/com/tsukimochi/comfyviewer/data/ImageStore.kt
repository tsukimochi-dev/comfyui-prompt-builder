package com.tsukimochi.comfyviewer.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tsukimochi.comfyviewer.core.GenParams
import com.tsukimochi.comfyviewer.core.HistoryEntry
import com.tsukimochi.comfyviewer.core.HistoryParser
import com.tsukimochi.comfyviewer.core.ImageKeys
import com.tsukimochi.comfyviewer.core.ImageRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

/** アプリ内にキャッシュした1枚 */
data class CachedImage(
    /** "<source>:<promptId>:<type>/<subfolder>/<filename>"（同じファイル名の使い回しでも混ざらない） */
    val key: String,
    val source: String,
    val promptId: String?,
    val filename: String,
    val subfolder: String,
    val type: String,
    /** 原寸のファイル名（まだ落としていないこともある） */
    val localName: String,
    /** 一覧用の小さいサムネ（JPEG） */
    val thumbName: String?,
    val hasFull: Boolean,
    /** 原寸のバイト数（落とした or HEAD で分かったとき） */
    val fullBytes: Long?,
    val dateKey: String,        // yyyy-MM-dd (JST)
    val timestampMs: Long,
    val params: GenParams?,
    val favorite: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key); put("source", source); promptId?.let { put("promptId", it) }
        put("filename", filename); put("subfolder", subfolder); put("type", type)
        put("localName", localName); thumbName?.let { put("thumbName", it) }; put("hasFull", hasFull)
        fullBytes?.let { put("fullBytes", it) }
        put("dateKey", dateKey); put("ts", timestampMs)
        params?.let { put("params", it.toJson()) }
        if (favorite) put("favorite", true)
    }

    companion object {
        fun fromJson(o: JSONObject): CachedImage {
            val source = o.optString("source", "history")
            val promptId = if (o.has("promptId")) o.optString("promptId") else null
            val ref = ImageRef(o.optString("filename"), o.optString("subfolder"), o.optString("type", "output"))
            return CachedImage(
                // v1 のキー（promptId なし）は v2 の形に直す
                key = ImageKeys.key(source, promptId, ref),
                source = source, promptId = promptId,
                filename = ref.filename, subfolder = ref.subfolder, type = ref.type,
                localName = o.getString("localName"),
                thumbName = o.optStringOrNullCompat("thumbName"),
                hasFull = o.optBoolean("hasFull", true), // v1 は全部原寸
                fullBytes = if (o.has("fullBytes")) o.optLong("fullBytes") else null,
                dateKey = o.optString("dateKey"), timestampMs = o.optLong("ts"),
                params = GenParams.fromJson(o.optJSONObject("params")),
                favorite = o.optBoolean("favorite", false),
            )
        }
    }
}

private fun JSONObject.optStringOrNullCompat(k: String): String? = if (has(k) && !isNull(k)) optString(k) else null

/** 日付ごとの使用量 */
data class DateUsage(val dateKey: String, val count: Int, val fullCount: Int, val fullBytes: Long, val thumbBytes: Long, val favorites: Int) {
    val total get() = fullBytes + thumbBytes
}

/** 原寸を落とすか、サムネだけにするか */
enum class FetchMode { FULL, THUMB }

/**
 * 画像とメタデータをアプリ専用領域(noBackupFilesDir)にだけ保存する。
 * MediaStore / 外部ストレージには一切書かないので、ギャラリーには出ない。
 */
class ImageStore(context: Context) {
    private val root = File(context.noBackupFilesDir, "comfy_cache").apply { mkdirs() }
    val imageDir = File(root, "images").apply { mkdirs() }
    val thumbDir = File(root, "thumbs").apply { mkdirs() }
    private val graphDir = File(root, "graphs").apply { mkdirs() }
    private val indexFile = File(root, "index.json")
    private val seenFile = File(root, "seen_prompts.json")
    private val mutex = Mutex()

    private val _images = MutableStateFlow<List<CachedImage>>(emptyList())
    /** 新しい順 */
    val images: StateFlow<List<CachedImage>> = _images

    private val seen = LinkedHashSet<String>()

    init {
        // 念のため .nomedia も置く（そもそもアプリ専用領域なのでスキャン対象外）
        runCatching {
            File(root, ".nomedia").createNewFile(); File(imageDir, ".nomedia").createNewFile(); File(thumbDir, ".nomedia").createNewFile()
        }
        _images.value = load()
        runCatching {
            val a = JSONArray(seenFile.readText())
            for (i in 0 until a.length()) seen.add(a.getString(i))
        }
        // v1 から上がってきたときは、キャッシュ済みの promptId を「見た」ことにする
        if (seen.isEmpty()) _images.value.mapNotNullTo(seen) { it.promptId }
    }

    fun fileOf(img: CachedImage) = File(imageDir, img.localName)
    fun thumbOf(img: CachedImage): File? = img.thumbName?.let { File(thumbDir, it) }?.takeIf { it.exists() }
    /** 一覧に出す画像（サムネ優先、なければ原寸） */
    fun gridFileOf(img: CachedImage): File? = thumbOf(img) ?: fileOf(img).takeIf { img.hasFull && it.exists() }

    private fun load(): List<CachedImage> = runCatching {
        val arr = JSONObject(indexFile.readText()).getJSONArray("images")
        (0 until arr.length()).map { CachedImage.fromJson(arr.getJSONObject(it)) }
            .map { img ->
                val full = File(imageDir, img.localName)
                val has = full.exists()
                img.copy(hasFull = has, fullBytes = if (has) full.length() else img.fullBytes)
            }
            .filter { it.hasFull || (it.thumbName != null && File(thumbDir, it.thumbName).exists()) }
            .distinctBy { it.key }
            .sortedWith(ORDER)
    }.getOrDefault(emptyList())

    private fun save(list: List<CachedImage>) {
        val tmp = File(root, "index.json.tmp")
        tmp.writeText(JSONObject().put("version", 2).put("images", JSONArray().apply { list.forEach { put(it.toJson()) } }).toString())
        tmp.renameTo(indexFile)
    }

    private fun saveSeen() {
        val tmp = File(root, "seen_prompts.json.tmp")
        tmp.writeText(JSONArray().apply { seen.forEach { put(it) } }.toString())
        tmp.renameTo(seenFile)
    }

    fun contains(key: String) = _images.value.any { it.key == key }
    fun find(key: String) = _images.value.firstOrNull { it.key == key }

    // ---- 差分同期用：取り込み済みの履歴(prompt_id) ----
    fun isSeen(promptId: String) = synchronized(seen) { promptId in seen }
    fun seenCount() = synchronized(seen) { seen.size }
    suspend fun markSeen(ids: Collection<String>) = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext
        synchronized(seen) { seen.addAll(ids); saveSeen() }
    }
    suspend fun clearSeen() = withContext(Dispatchers.IO) { synchronized(seen) { seen.clear(); saveSeen() } }

    fun graphFor(promptId: String?): JSONObject? = promptId?.let {
        runCatching { JSONObject(File(graphDir, safeName(it) + ".json").readText()) }.getOrNull()
    }

    /**
     * 履歴エントリの画像のうちキャッシュにないものを取り込む。
     * mode=FULL なら原寸を落としてサムネは手元で作る。THUMB なら軽いプレビュー(webp)からサムネだけ作る。
     */
    suspend fun ingest(
        entry: HistoryEntry,
        source: String,
        mode: FetchMode,
        client: ImageFetcher,
        onImage: () -> Unit = {},
    ): List<CachedImage> = withContext(Dispatchers.IO) {
        entry.graph?.let { g ->
            val f = File(graphDir, safeName(entry.promptId) + ".json")
            if (!f.exists()) runCatching { f.writeText(g.toString()) }
        }
        val result = ArrayList<CachedImage>()
        for (ref in entry.images) {
            val key = ImageKeys.key(source, entry.promptId, ref)
            val existing = find(key)
            if (existing != null) {
                result += if (mode == FetchMode.FULL && !existing.hasFull) ensureFull(existing, client) else existing
                continue
            }
            val base = ImageKeys.localBase(key)
            val ext = ref.filename.substringAfterLast('.', "png").take(5).lowercase()
            val localName = "$base.$ext"
            val full = File(imageDir, localName)
            val thumbName = "$base.jpg"
            val thumb = File(thumbDir, thumbName)
            var fullBytes: Long? = null
            if (mode == FetchMode.FULL) {
                if (!full.exists()) client.download(ref, full)
                fullBytes = full.length()
                if (!thumb.exists()) Thumbs.fromFile(full, thumb)
            } else {
                if (!thumb.exists()) {
                    val tmp = File(thumbDir, "$base.preview.part")
                    try {
                        client.downloadPreview(ref, tmp)
                        Thumbs.fromFile(tmp, thumb)
                    } finally { tmp.delete() }
                }
                fullBytes = runCatching { client.sizeOf(ref) }.getOrNull()
            }
            onImage()
            val now = Instant.now()
            val img = CachedImage(
                key = key, source = source, promptId = entry.promptId,
                filename = ref.filename, subfolder = ref.subfolder, type = ref.type,
                localName = localName, thumbName = if (thumb.exists()) thumbName else null,
                hasFull = full.exists(), fullBytes = fullBytes,
                dateKey = HistoryParser.dateKey(ref, entry.timestampMs, now),
                timestampMs = entry.timestampMs ?: now.toEpochMilli(),
                params = entry.params,
            )
            result += upsert(img)
        }
        result
    }

    private suspend fun upsert(img: CachedImage): CachedImage = mutex.withLock {
        val cur = _images.value
        val i = cur.indexOfFirst { it.key == img.key }
        val merged = if (i >= 0) img.copy(favorite = cur[i].favorite) else img
        val list = (if (i >= 0) cur.toMutableList().apply { set(i, merged) } else cur + merged).sortedWith(ORDER)
        save(list)
        _images.value = list
        merged
    }

    private suspend fun update(key: String, f: (CachedImage) -> CachedImage): CachedImage? = mutex.withLock {
        val cur = _images.value
        val i = cur.indexOfFirst { it.key == key }
        if (i < 0) return@withLock null
        val n = f(cur[i])
        val list = cur.toMutableList().apply { set(i, n) }
        save(list)
        _images.value = list
        n
    }

    /** 原寸がなければ落とす（全画面で開いたとき） */
    suspend fun ensureFull(img: CachedImage, client: ImageFetcher): CachedImage = withContext(Dispatchers.IO) {
        val full = fileOf(img)
        if (!full.exists()) client.download(ImageRef(img.filename, img.subfolder, img.type), full)
        var thumbName = img.thumbName
        if (thumbOf(img) == null) {
            val t = ImageKeys.localBase(img.key) + ".jpg"
            if (Thumbs.fromFile(full, File(thumbDir, t))) thumbName = t
        }
        update(img.key) { it.copy(hasFull = true, fullBytes = full.length(), thumbName = thumbName) } ?: img
    }

    suspend fun setFavorite(key: String, fav: Boolean) = withContext(Dispatchers.IO) { update(key) { it.copy(favorite = fav) } }

    /** 日付ごとの使用量（新しい日付が先） */
    suspend fun usageByDate(): List<DateUsage> = withContext(Dispatchers.Default) {
        _images.value.groupBy { it.dateKey }.map { (d, list) ->
            DateUsage(
                d, list.size, list.count { it.hasFull },
                list.filter { it.hasFull }.sumOf { fileOf(it).length() },
                list.sumOf { thumbOf(it)?.length() ?: 0L },
                list.count { it.favorite },
            )
        }.sortedByDescending { it.dateKey }
    }

    /**
     * 日付ごとに消す。fullOnly=true は原寸だけ消してサムネと一覧は残す（開けばまた落とせる）。
     * keepFavorites=true ならお気に入りは残す。消した枚数を返す。
     */
    suspend fun deleteByDate(dateKey: String?, fullOnly: Boolean, keepFavorites: Boolean): Int = withContext(Dispatchers.IO) {
        mutex.withLock {
            var n = 0
            val out = ArrayList<CachedImage>()
            for (img in _images.value) {
                val target = (dateKey == null || img.dateKey == dateKey) && !(keepFavorites && img.favorite)
                if (!target) { out += img; continue }
                if (fullOnly) {
                    if (img.hasFull) {
                        // サムネがなければ一覧に出せないので、作ってから消す
                        var tn = img.thumbName
                        if (thumbOf(img) == null) {
                            val t = ImageKeys.localBase(img.key) + ".jpg"
                            tn = if (Thumbs.fromFile(fileOf(img), File(thumbDir, t))) t else null
                        }
                        if (tn == null) { out += img; continue }
                        fileOf(img).delete(); n++
                        out += img.copy(hasFull = false, thumbName = tn)
                    } else out += img
                } else {
                    fileOf(img).delete(); thumbOf(img)?.delete(); n++
                }
            }
            save(out)
            _images.value = out
            n
        }
    }

    suspend fun clearAll() = withContext(Dispatchers.IO) {
        mutex.withLock {
            imageDir.listFiles()?.forEach { if (it.name != ".nomedia") it.delete() }
            thumbDir.listFiles()?.forEach { if (it.name != ".nomedia") it.delete() }
            graphDir.listFiles()?.forEach { it.delete() }
            save(emptyList())
            _images.value = emptyList()
        }
    }

    fun fullBytesTotal(): Long = imageDir.listFiles()?.filter { it.name != ".nomedia" }?.sumOf { it.length() } ?: 0
    fun thumbBytesTotal(): Long = thumbDir.listFiles()?.filter { it.name != ".nomedia" }?.sumOf { it.length() } ?: 0
    fun totalBytes(): Long = fullBytesTotal() + thumbBytesTotal()

    companion object {
        private val ORDER = compareByDescending<CachedImage> { it.dateKey }
            .thenByDescending { it.timestampMs }.thenByDescending { it.filename }

        private fun safeName(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_")
    }
}

/** 画像の取り寄せ（ComfyClient が実装。テストで差し替えやすいように分けてある） */
interface ImageFetcher {
    suspend fun download(ref: ImageRef, dest: File)
    /** 軽いプレビュー（/view?...&preview=webp;50） */
    suspend fun downloadPreview(ref: ImageRef, dest: File)
    /** 原寸のバイト数（HEAD）。わからなければ null */
    suspend fun sizeOf(ref: ImageRef): Long?
}

object Thumbs {
    const val MAX_SIDE = 400

    /** 画像ファイルから長辺 MAX_SIDE くらいの JPEG サムネを作る */
    fun fromFile(src: File, dest: File, maxSide: Int = MAX_SIDE): Boolean = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return false
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
        val out = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true) else bmp
        val tmp = File(dest.parentFile, dest.name + ".part")
        tmp.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        if (out !== bmp) out.recycle()
        bmp.recycle()
        tmp.renameTo(dest)
    }.getOrDefault(false)
}
