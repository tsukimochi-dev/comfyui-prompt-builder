package com.tsukimochi.comfyviewer.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/**
 * v3.3: 全画面ビューアーの長押しメニュー（コピー / ダウンロード）。
 *
 * - コピー: アプリのキャッシュ（cache/clip/）に1枚だけ写して、FileProvider の content:// をクリップボードへ。
 * - ダウンロード: 端末の Download/ComfyViewer/ に保存。フォルダには必ず .nomedia を置き、
 *   MediaStore の Images には登録しない（スマホのギャラリーに出さない）。
 *   保存したあと Images に載っていないか確かめて、載っていたら消して保存をやめる（プライバシー優先）。
 */
object ImageExport {
    const val FOLDER = "ComfyViewer"
    const val NOMEDIA = ".nomedia"
    val RELATIVE_PATH = Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "/"

    sealed class Result {
        data class Saved(val where: String, val uri: Uri?) : Result()
        data class Failed(val reason: String) : Result()
        object NeedsPermission : Result()
    }

    /** テスト用：最後にコピーしたクリップボード */
    @androidx.annotation.VisibleForTesting internal var lastClipboard: ClipboardManager? = null

    fun authority(ctx: Context) = ctx.packageName + ".fileprovider"

    fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/png"
    }

    /** クリップボードに画像を置く。返り値は渡した content:// */
    fun copyToClipboard(ctx: Context, src: File, displayName: String): Uri {
        val dir = File(ctx.cacheDir, "clip").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // 前にコピーしたものは残さない
        val out = File(dir, safeName(displayName))
        src.copyTo(out, overwrite = true)
        val uri = FileProvider.getUriForFile(ctx, authority(ctx), out)
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newUri(ctx.contentResolver, displayName, uri))
        lastClipboard = cm
        return uri
    }

    fun safeName(name: String): String = name.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").ifBlank { "image.png" }

    /** Android 8〜9 は書き込み権限が要る */
    fun needsLegacyPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun download(ctx: Context, src: File, displayName: String, legacyGranted: Boolean = false): Result {
        if (!src.exists()) return Result.Failed("原寸がまだ端末にないよ")
        val name = safeName(displayName)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) downloadQ(ctx, src, name)
        else if (!legacyGranted) Result.NeedsPermission
        else downloadLegacy(src, name)
    }

    // ---------- Android 10 以上：MediaStore Downloads ----------

    private fun downloadsUri(): Uri = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    private fun downloadQ(ctx: Context, src: File, name: String): Result {
        val cr = ctx.contentResolver
        if (!ensureNomediaQ(ctx)) return Result.Failed(".nomedia を置けなかったので、ギャラリーに出ないよう保存をやめたよ")
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(name))
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = cr.insert(downloadsUri(), values) ?: return Result.Failed("保存先を作れなかったよ")
        try {
            cr.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } }
                ?: throw IllegalStateException("書き込めなかったよ")
            cr.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Throwable) {
            runCatching { cr.delete(uri, null, null) }
            return Result.Failed("保存できなかったよ: ${e.message ?: e.javaClass.simpleName}")
        }
        // ギャラリー（Images）に載っていたら消す。ギャラリーに出さないのが最優先
        if (inImages(ctx, uri)) {
            runCatching { cr.delete(uri, null, null) }
            return Result.Failed("この端末だとギャラリーに出ちゃうので、保存をやめたよ")
        }
        return Result.Saved("Download/$FOLDER/$name", uri)
    }

    /** Download/ComfyViewer/.nomedia を用意する（ファイルAPI → だめなら MediaStore） */
    fun ensureNomediaQ(ctx: Context): Boolean {
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
        val f = File(dir, NOMEDIA)
        if (f.exists()) return true
        if (runCatching { dir.mkdirs(); f.createNewFile() || f.exists() }.getOrDefault(false)) return true
        val cr = ctx.contentResolver
        // すでに MediaStore 側にある？
        val exists = runCatching {
            cr.query(downloadsUri(), arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.MediaColumns.DISPLAY_NAME}=?",
                arrayOf(RELATIVE_PATH, NOMEDIA), null)?.use { it.count > 0 } ?: false
        }.getOrDefault(false)
        if (exists) return true
        val uri = runCatching {
            cr.insert(downloadsUri(), ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, NOMEDIA)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
            })
        }.getOrNull() ?: return false
        return runCatching { cr.openOutputStream(uri)?.use { } ; true }.getOrDefault(false)
    }

    /** その行が MediaStore.Images（ギャラリーが見る場所）に載っているか */
    fun inImages(ctx: Context, uri: Uri): Boolean {
        val id = runCatching { ContentUris.parseId(uri) }.getOrNull() ?: return false
        return runCatching {
            ctx.contentResolver.query(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns._ID}=?", arrayOf(id.toString()), null)
                ?.use { it.count > 0 } ?: false
        }.getOrDefault(false)
    }

    // ---------- Android 8〜9：ファイルに直接（メディアスキャンはしない） ----------

    private fun downloadLegacy(src: File, name: String): Result {
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER)
        return try {
            dir.mkdirs()
            File(dir, NOMEDIA).let { if (!it.exists()) it.createNewFile() }
            var out = File(dir, name)
            var i = 1
            while (out.exists()) { out = File(dir, name.substringBeforeLast('.') + "($i)." + name.substringAfterLast('.', "png")); i++ }
            src.copyTo(out)
            Result.Saved("Download/$FOLDER/${out.name}", null)
        } catch (e: Throwable) {
            Result.Failed("保存できなかったよ: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}
