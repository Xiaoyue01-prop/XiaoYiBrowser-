package com.example.webedge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.net.URI
import java.text.Normalizer

internal data class NotifyWatch(
    val id: String, val url: String, val title: String, val kind: String, val selector: String,
    val latest: Long, val latestUrl: String, val checkedAt: Long = 0, val status: String = "",
) {
    companion object {
        fun fromCloud(row: JSONObject): NotifyWatch {
            val id = row.getString("id")
            val kind = row.getString("kind")
            val url = row.getString("url")
            val selector = row.getString("selector")
            val latestUrl = row.getString("latest_url")
            val latest = NotifyReleaseNumber.milli(row.getString("latest"))
            require(id.matches(Regex("[0-9a-f-]{36}")) && kind in setOf("chapter", "episode"))
            require(NotifySavedRelease.validUrl(url) != null && NotifyReleaseNumber.sameSource(url, latestUrl))
            require(NotifyLocalCheck.validSelector(selector) && latest != null)
            return NotifyWatch(id, url, row.getString("title"), kind, selector, latest, latestUrl)
        }
    }
}

internal data class NotifyObservation(val number: Long, val label: String, val url: String)
internal data class NotifyPending(val id: String, val watchId: String, val title: String, val kind: String, val observation: NotifyObservation) {
    fun event() = JSONObject().put("id", id).put("watch_id", watchId)
        .put("title", title).put("kind", kind).put("number", NotifyReleaseNumber.display(observation.number))
        .put("url", observation.url)

    fun upload() = JSONObject().put("id", watchId).put("label", observation.label).put("url", observation.url)
}

internal object NotifyReleaseNumber {
    private val chapter = Regex("""^(?:chương|chapter|chap|第)\s*([0-9]{1,7}(?:[.,][0-9]{1,3})?)\s*(?:章|話|话)?(?:\s|$|[:：–—-])""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("[\\p{Z}\\s\\uFEFF]+")
    private val episode = Regex("""^(?:tập|episode|ep\.?|第)\s*([0-9]{1,7}(?:[.,][0-9]{1,3})?)\s*(?:集|話|话)?(?:\s|$|[:：–—-])""", RegexOption.IGNORE_CASE)

    fun milli(value: String): Long? = runCatching {
        BigDecimal(value.replace(',', '.')).movePointRight(3).longValueExact()
    }.getOrNull()?.takeIf { it in 0..9_999_999_999L }

    fun display(value: Long): String = BigDecimal.valueOf(value, 3).stripTrailingZeros().toPlainString()

    fun sameSource(base: String, link: String): Boolean {
        if (NotifySavedRelease.validUrl(link) == null) return false
        val source = URI(base)
        val candidate = URI(link)
        return source.host.equals(candidate.host, ignoreCase = true) &&
            source.normalize().rawPath.orEmpty().ifEmpty { "/" } != candidate.normalize().rawPath.orEmpty().ifEmpty { "/" }
    }

    fun latest(watch: NotifyWatch, links: JSONArray): NotifyObservation? {
        var best: NotifyObservation? = null
        for (i in 0 until links.length()) {
            val row = links.optJSONObject(i) ?: continue
            val label = row.optString("label").trim().take(120)
            val normalized = Normalizer.normalize(label, Normalizer.Form.NFKC)
                .replace(whitespace, " ").trim()
            val isChapter = watch.kind == "chapter"
            if (isChapter && '集' in normalized || !isChapter && '章' in normalized) continue
            val number = (if (isChapter) chapter else episode).find(normalized)?.groupValues?.get(1)
                ?.let(::milli) ?: continue
            val url = row.optString("url")
            if (!sameSource(watch.url, url)) continue
            if (best == null || number > best.number) best = NotifyObservation(number, label, url)
        }
        return best
    }
}

/** One transaction commits each new local release, notification and upload intent. */
internal class NotifyLocalStore(context: Context) : SQLiteOpenHelper(
    context.applicationContext, context.noBackupFilesDir.resolve("summit-notify-local.db").absolutePath, null, 1,
) {
    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE catalog(subject TEXT PRIMARY KEY)")
        db.execSQL("""CREATE TABLE watch(
            subject TEXT NOT NULL, id TEXT NOT NULL, url TEXT NOT NULL, title TEXT NOT NULL, kind TEXT NOT NULL,
            selector TEXT NOT NULL, latest INTEGER NOT NULL, latest_url TEXT NOT NULL,
            checked_at INTEGER NOT NULL DEFAULT 0, status TEXT NOT NULL DEFAULT '', PRIMARY KEY(subject,id)
        )""")
        db.execSQL("""CREATE TABLE pending(
            subject TEXT NOT NULL, id TEXT NOT NULL, watch_id TEXT NOT NULL, title TEXT NOT NULL, kind TEXT NOT NULL,
            number INTEGER NOT NULL, label TEXT NOT NULL, url TEXT NOT NULL,
            alert INTEGER NOT NULL DEFAULT 1, upload INTEGER NOT NULL DEFAULT 1, error TEXT,
            PRIMARY KEY(subject,id), FOREIGN KEY(subject,watch_id) REFERENCES watch(subject,id) ON DELETE CASCADE
        )""")
        db.execSQL("CREATE INDEX pending_watch ON pending(subject,watch_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unknown Notify schema")

    fun initialized(subject: String): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM catalog WHERE subject=?", arrayOf(subject)).use { it.moveToFirst() }

    fun watches(subject: String): List<NotifyWatch> = readableDatabase.rawQuery(
        """SELECT id,url,title,kind,selector,latest,latest_url,checked_at,status FROM watch
            WHERE subject=? ORDER BY checked_at,id""", arrayOf(subject),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(NotifyWatch(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                cursor.getString(4), cursor.getLong(5), cursor.getString(6), cursor.getLong(7), cursor.getString(8),
            ))
        }
    }

    fun replace(subject: String, remote: List<NotifyWatch>) = transaction { db ->
        val ids = remote.mapTo(hashSetOf()) { it.id }
        for (watch in watches(subject)) if (watch.id !in ids) remove(subject, watch.id)
        for (watch in remote) put(db, subject, watch)
        db.insertWithOnConflict("catalog", null, ContentValues().apply { put("subject", subject) }, SQLiteDatabase.CONFLICT_IGNORE)
        db.execSQL("UPDATE pending SET error=NULL WHERE subject=? AND error IS NOT NULL", arrayOf(subject))
    }

    fun put(subject: String, watch: NotifyWatch) = transaction { put(it, subject, watch) }

    private fun put(db: SQLiteDatabase, subject: String, watch: NotifyWatch) {
        db.execSQL("""INSERT INTO watch(subject,id,url,title,kind,selector,latest,latest_url)
            VALUES(?,?,?,?,?,?,?,?) ON CONFLICT(subject,id) DO UPDATE SET
            url=excluded.url,title=excluded.title,kind=excluded.kind,selector=excluded.selector,
            latest_url=CASE WHEN excluded.latest>latest THEN excluded.latest_url ELSE latest_url END,
            latest=MAX(latest,excluded.latest)""",
            arrayOf<Any>(subject, watch.id, watch.url, watch.title, watch.kind, watch.selector, watch.latest, watch.latestUrl))
    }

    fun remove(subject: String, watchId: String) {
        writableDatabase.delete("watch", "subject=? AND id=?", arrayOf(subject, watchId))
    }

    fun record(subject: String, watch: NotifyWatch, observation: NotifyObservation?, status: String, now: Long): Boolean =
        transaction { db ->
            val rule = arrayOf(subject, watch.id, watch.url, watch.selector, watch.kind)
            db.update("watch", ContentValues().apply { put("checked_at", now); put("status", status) },
                "subject=? AND id=? AND url=? AND selector=? AND kind=?", rule)
            if (observation == null) return@transaction false
            val changed = db.update("watch", ContentValues().apply {
                put("latest", observation.number)
                put("latest_url", observation.url)
            }, "subject=? AND id=? AND url=? AND selector=? AND kind=? AND latest<?", rule + observation.number.toString())
            if (changed == 0) return@transaction false
            db.insertOrThrow("pending", null, ContentValues().apply {
                put("subject", subject)
                put("id", "${watch.id}:local:${observation.number}")
                put("watch_id", watch.id)
                put("title", watch.title)
                put("kind", watch.kind)
                put("number", observation.number)
                put("label", observation.label)
                put("url", observation.url)
            })
            true
        }

    fun alerts(subject: String) = pending(subject, "alert=1")
    fun uploads(subject: String) = pending(subject, "upload=1 AND error IS NULL")
    fun hasUploads(subject: String): Boolean = readableDatabase.rawQuery(
        "SELECT 1 FROM pending WHERE subject=? AND upload=1 AND error IS NULL LIMIT 1", arrayOf(subject),
    ).use { it.moveToFirst() }
    fun blockedUploads(subject: String): Int = readableDatabase.rawQuery(
        "SELECT COUNT(*) FROM pending WHERE subject=? AND upload=1 AND error IS NOT NULL", arrayOf(subject),
    ).use { it.moveToFirst(); it.getInt(0) }

    private fun pending(subject: String, filter: String): List<NotifyPending> = readableDatabase.rawQuery(
        "SELECT id,watch_id,title,kind,number,label,url FROM pending WHERE subject=? AND $filter ORDER BY rowid",
        arrayOf(subject),
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(NotifyPending(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                NotifyObservation(cursor.getLong(4), cursor.getString(5), cursor.getString(6)),
            ))
        }
    }

    fun alertDone(subject: String, id: String) = done(subject, id, "alert")
    fun uploadDone(subject: String, id: String) = done(subject, id, "upload")
    fun uploadRejected(subject: String, id: String, error: String) {
        writableDatabase.update("pending", ContentValues().apply { put("error", error) },
            "subject=? AND id=?", arrayOf(subject,id))
    }

    private fun done(subject: String, id: String, field: String) = transaction { db ->
        db.execSQL("UPDATE pending SET $field=0 WHERE subject=? AND id=?", arrayOf(subject,id))
        db.delete("pending", "subject=? AND id=? AND alert=0 AND upload=0", arrayOf(subject,id))
    }

    private inline fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        @Volatile private var store: NotifyLocalStore? = null

        fun get(context: Context): NotifyLocalStore = store ?: synchronized(this) {
            store ?: NotifyLocalStore(context).also { store = it }
        }
    }
}
