package com.tsukimochi.comfyviewer.data

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 翻訳の向き */
enum class TransDir(val label: String, val src: String, val dst: String) {
    JA_EN("日→英", TranslateLanguage.JAPANESE, TranslateLanguage.ENGLISH),
    EN_JA("英→日", TranslateLanguage.ENGLISH, TranslateLanguage.JAPANESE),
}

class TranslationModelMissing : Exception("翻訳モデルがまだないよ")

/**
 * ML Kit の端末内翻訳。文章の翻訳はスマホの中だけで行う（ネットに出るのは最初のモデルのダウンロードだけ）。
 * 日本語モデル（約30MB）を1回落とせば、日→英も英→日もオフラインで動く（英語は内蔵）。
 */
class OnDeviceTranslator {
    // ML Kit が使えない端末でもアプリが落ちないように、触るときまで作らない
    private val manager by lazy { RemoteModelManager.getInstance() }
    private val jaModel by lazy { TranslateRemoteModel.Builder(TranslateLanguage.JAPANESE).build() }

    suspend fun isModelReady(): Boolean = try {
        manager.getDownloadedModels(TranslateRemoteModel::class.java).await().any { it.language == TranslateLanguage.JAPANESE }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { false }

    suspend fun downloadModel(wifiOnly: Boolean) {
        try {
            val cond = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
            manager.download(jaModel, cond).await()
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { throw e
        } catch (e: Throwable) { throw IllegalStateException("この端末では翻訳機能が使えないみたい（${e.javaClass.simpleName}）", e) }
    }

    suspend fun deleteModel() { runCatching { manager.deleteDownloadedModel(jaModel).await() } }

    /** 行ごとに訳す（改行の形は保つ）。モデルがなければ TranslationModelMissing */
    suspend fun translate(text: String, dir: TransDir): String {
        if (!isModelReady()) throw TranslationModelMissing()
        val client = try {
            Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(dir.src).setTargetLanguage(dir.dst).build())
        } catch (e: Throwable) { throw IllegalStateException("この端末では翻訳機能が使えないみたい（${e.javaClass.simpleName}）", e) }
        try {
            return text.split("\n").map { line ->
                if (line.isBlank()) line else client.translate(line).await()
            }.joinToString("\n")
        } finally {
            client.close()
        }
    }
}

suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
