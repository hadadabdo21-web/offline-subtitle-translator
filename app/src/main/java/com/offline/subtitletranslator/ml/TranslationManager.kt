package com.offline.subtitletranslator.ml

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.LinkedHashMap

sealed class TranslationModelState {
    data object Checking : TranslationModelState()
    data object NotDownloaded : TranslationModelState()
    data object Downloading : TranslationModelState()
    data object Ready : TranslationModelState()
    data class Error(val message: String) : TranslationModelState()
}

class TranslationManager {

    private val modelManager = RemoteModelManager.getInstance()
    private val arabicModel = TranslateRemoteModel.Builder(TranslateLanguage.ARABIC).build()
    private val options = TranslatorOptions.Builder()
        .setSourceLanguage(TranslateLanguage.ENGLISH)
        .setTargetLanguage(TranslateLanguage.ARABIC)
        .build()

    @Volatile
    private var translator: Translator? = null
    private val cacheMutex = Mutex()
    private val lruCache = object : LinkedHashMap<String, String>(200, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > 200
        }
    }

    private fun getOrCreateTranslator(): Translator {
        val current = translator
        if (current != null) return current
        return synchronized(this) {
            translator ?: Translation.getClient(options).also { translator = it }
        }
    }

    suspend fun isModelDownloaded(): Boolean {
        return try {
            modelManager.isModelDownloaded(arabicModel).await()
        } catch (_: Exception) {
            false
        }
    }

    suspend fun downloadModel(onStateChanged: (TranslationModelState) -> Unit): Result<Unit> {
        return try {
            onStateChanged(TranslationModelState.Downloading)
            // Allow download on Wi-Fi or mobile data so phone-only users aren't blocked
            val conditions = DownloadConditions.Builder().build()
            getOrCreateTranslator().downloadModelIfNeeded(conditions).await()
            onStateChanged(TranslationModelState.Ready)
            Result.success(Unit)
        } catch (e: Exception) {
            val msg = "فشل تحميل حزمة الترجمة العربية: ${e.localizedMessage ?: "تأكد من الاتصال بالإنترنت"}"
            onStateChanged(TranslationModelState.Error(msg))
            Result.failure(e)
        }
    }

    suspend fun translate(englishText: String): String {
        val cleaned = englishText.trim()
        if (cleaned.isEmpty()) return ""

        val cached = cacheMutex.withLock { lruCache[cleaned] }
        if (cached != null) return cached

        return try {
            val translated = getOrCreateTranslator().translate(cleaned).await().trim()
            if (translated.isNotEmpty()) {
                cacheMutex.withLock { lruCache[cleaned] = translated }
            }
            translated
        } catch (_: Exception) {
            ""
        }
    }

    fun close() {
        synchronized(this) {
            runCatching { translator?.close() }
            translator = null
        }
    }
}
