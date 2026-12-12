package com.example.webedge

import com.google.android.gms.tasks.Task
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.suspendCancellableCoroutine

/** Local language ID only; no translator, downloads, persistence or network requests. */
internal object LinguaLanguageIdentifier {
    suspend fun identifySelection(text: String, context: String?): String? {
        val identifier = LanguageIdentification.getClient()
        try {
            val candidates = identifier.identifyPossibleLanguages(text).awaitLanguage().map {
                SmartActionDetector.Candidate(it.languageTag, it.confidence)
            }
            val direct = SmartActionDetector.choose(candidates)
            val tag = direct ?: if (text.length <= 32 && !context.isNullOrBlank() && context.length > text.length && context.count { it.isLetter() } - text.count { it.isLetter() } >= 12) {
                val around = identifier.identifyPossibleLanguages(context.take(224)).awaitLanguage().map {
                    SmartActionDetector.Candidate(it.languageTag, it.confidence)
                }
                SmartActionDetector.chooseWithContext(candidates, around)
            } else null
            // Do not pretend a romanized-language ID is a supported translation input.
            if (tag == null || tag.contains("-Latn", ignoreCase = true)) return null
            return TranslateLanguage.fromLanguageTag(tag)?.takeUnless { it == TranslateLanguage.VIETNAMESE }
        } finally { identifier.close() }
    }
}

private suspend fun <T> Task<T>.awaitLanguage(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (cont.isActive) {
            if (task.isCanceled) cont.cancel()
            else if (task.isSuccessful) cont.resumeWith(Result.success(task.result))
            else cont.resumeWith(Result.failure(task.exception ?: IllegalStateException("Language ID failed")))
        }
    }
}
