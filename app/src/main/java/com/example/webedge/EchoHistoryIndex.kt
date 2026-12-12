package com.example.webedge

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Stores only searchable article text, bound to a visit already present in Store. */
internal class EchoHistoryIndex(context: Context) {
    private data class Article(val visit: EchoHistorySearch.Visit, val text: String) {
        val folded = EchoHistorySearch.fold(text)
    }
    private sealed interface Change {
        data class Keep(val visits: Set<EchoHistorySearch.Visit>, val afterDelete: Boolean) : Change
        data class Add(val visit: EchoHistorySearch.Visit, val text: String) : Change
    }

    private val file = AtomicFile(File(context.noBackupFilesDir, "echo_history_v1.enc"))
    private val changes = Channel<Change>(Channel.UNLIMITED)
    private val indexed = MutableStateFlow<Map<EchoHistorySearch.Visit, String>>(emptyMap())
    val bodies = indexed.asStateFlow()

    // One coherent, in-memory snapshot for search-result presentation. No new disk records.
    data class Presentation(
        val folded: Map<EchoHistorySearch.Visit, String> = emptyMap(),
        val original: Map<EchoHistorySearch.Visit, String> = emptyMap()
    )
    private val presentationState = MutableStateFlow(Presentation())
    val presentation = presentationState.asStateFlow()

    private fun publish(articles: List<Article>) {
        val folded = articles.associate { it.visit to it.folded }
        indexed.value = folded
        presentationState.value = Presentation(folded, articles.associate { it.visit to it.text })
    }

    init {
        CoroutineScope(Dispatchers.IO).launch { maintainIndex() }
    }

    fun retain(history: List<Entry>, afterDelete: Boolean = false) {
        changes.trySend(Change.Keep(history.mapTo(HashSet(), EchoHistorySearch::visit), afterDelete))
    }

    fun add(entry: Entry, text: String) {
        changes.trySend(Change.Add(EchoHistorySearch.visit(entry), text.take(MAX_ARTICLE_CHARS)))
    }

    private suspend fun maintainIndex() {
        var articles = emptyList<Article>()
        var readable = true
        var dirty = false
        try {
            articles = read()
        } catch (_: Exception) {
            readable = false
            Log.w(TAG, "Article index unavailable")
        }

        var visits = emptySet<EchoHistorySearch.Visit>()
        for (change in changes) {
            val deletingHistory = change is Change.Keep && change.afterDelete
            val next = when (change) {
                is Change.Keep -> {
                    visits = change.visits
                    if (!readable && deletingHistory) {
                        // Without the key there is no safe way to retain a subset after a deletion.
                        dirty = true
                    }
                    articles.filter { it.visit in visits }
                }
                is Change.Add -> {
                    if (!readable || change.visit !in visits || change.text.isBlank()) continue
                    val previous = articles.filter { it.visit.url != change.visit.url }
                    bounded(listOf(Article(change.visit, change.text)) + previous)
                }
            }
            if (next != articles) {
                articles = next
                dirty = true
            }
            publish(articles)
            if (!dirty) continue
            try {
                persist(articles)
                dirty = false
                readable = true
            } catch (_: Exception) {
                // When a filtered rewrite fails, discarding the cache is safer than retaining deleted text.
                if (deletingHistory && runCatching { persist(emptyList()) }.isSuccess) {
                    articles = emptyList()
                    publish(emptyList())
                    dirty = false
                    readable = true
                } else {
                    Log.w(TAG, "Could not update article index")
                }
            }
        }
    }

    private fun bounded(articles: List<Article>): List<Article> {
        var bytes = 0
        return articles.take(MAX_ARTICLES).takeWhile { article ->
            bytes += article.text.toByteArray(Charsets.UTF_8).size + article.visit.url.toByteArray(Charsets.UTF_8).size
            bytes <= MAX_TEXT_BYTES
        }
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(ALIAS)) return checkNotNull(store.getKey(ALIAS, null) as? SecretKey)
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
    }

    private fun read(): List<Article> {
        val cipherText = try {
            file.readFully().also { check(it.size <= MAX_FILE_BYTES) }.toString(Charsets.UTF_8)
        } catch (e: FileNotFoundException) {
            if (file.baseFile.exists()) throw e
            return emptyList()
        }
        val json = JSONArray(RecordCipher.open(key(create = false), ALIAS, cipherText))
        check(json.length() <= MAX_ARTICLES)
        return List(json.length()) { i ->
            val record = json.getJSONObject(i)
            val visit = EchoHistorySearch.Visit(record.getString("url"), record.getLong("time"))
            Article(visit, record.getString("text"))
        }
    }

    private fun persist(articles: List<Article>) {
        if (articles.isEmpty()) {
            file.delete()
            check(!file.baseFile.exists())
            return
        }
        val json = JSONArray()
        for ((visit, text) in articles) {
            json.put(JSONObject().put("url", visit.url).put("time", visit.time).put("text", text))
        }
        val sealed = RecordCipher.seal(key(create = !file.baseFile.exists()), ALIAS, json.toString())
            .toByteArray(Charsets.UTF_8)
        check(sealed.size <= MAX_FILE_BYTES)
        val output = file.startWrite()
        try {
            output.write(sealed)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
        check(file.readFully().contentEquals(sealed))
    }

    private companion object {
        const val TAG = "EchoHistoryIndex"
        const val ALIAS = "summit.echo.history.v1"
        const val MAX_ARTICLE_CHARS = 12_000
        const val MAX_ARTICLES = 160
        const val MAX_TEXT_BYTES = 1024 * 1024
        const val MAX_FILE_BYTES = 4 * 1024 * 1024
    }
}
