package app.albumshuffle

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction

/** The cached album: every photo's URL, and which photos have been seen this cycle. */
class PhotoStore private constructor(context: Context) :
    SQLiteOpenHelper(context, "photos.db", null, 1) {

    private val prefs = context.getSharedPreferences("album", Context.MODE_PRIVATE)

    val link: String? get() = prefs.getString("link", null)
    val title: String get() = prefs.getString("title", null).orEmpty()
    val lastSync: Long get() = prefs.getLong("lastSync", 0)
    private val albumId: String? get() = prefs.getString("albumId", null)
    private val albumKey: String? get() = prefs.getString("albumKey", null)

    /** How often the photo changes, one of [ShuffleWorker.INTERVALS]. */
    var intervalMinutes: Int
        get() = prefs.getInt("intervalMinutes", 60)
        set(value) = prefs.edit { putInt("intervalMinutes", value) }

    /** Only change photos and sync on unmetered connections. */
    var wifiOnly: Boolean
        get() = prefs.getBoolean("wifiOnly", false)
        set(value) = prefs.edit { putBoolean("wifiOnly", value) }

    /** When a failed image last triggered an early sync. */
    var lastRepair: Long
        get() = prefs.getLong("lastRepair", 0)
        set(value) = prefs.edit { putLong("lastRepair", value) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE photos (
                id TEXT PRIMARY KEY NOT NULL,
                url TEXT NOT NULL,
                width INTEGER NOT NULL,
                height INTEGER NOT NULL,
                taken_at INTEGER NOT NULL,
                seen_at INTEGER,
                failures INTEGER NOT NULL DEFAULT 0
            )"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun save(link: String, album: Album) {
        writableDatabase.transaction {
            if (album.id != albumId) delete("photos", null, null)
            for (photo in album.photos) {
                val values = ContentValues().apply {
                    put("url", photo.url)
                    put("width", photo.width)
                    put("height", photo.height)
                    put("taken_at", photo.takenAt)
                }
                if (update("photos", values, "id = ?", arrayOf(photo.id)) == 0) {
                    values.put("id", photo.id)
                    insertOrThrow("photos", null, values)
                }
            }
            if (album.complete) {
                val current = album.photos.mapTo(HashSet()) { it.id }
                for (id in ids(this) - current) delete("photos", "id = ?", arrayOf(id))
            }
        }
        prefs.edit {
            putString("link", link)
            putString("albumId", album.id)
            putString("albumKey", album.key)
            putString("title", album.title)
            putLong("lastSync", System.currentTimeMillis())
        }
    }

    fun photoIds(): Set<String> = ids(readableDatabase)

    private fun ids(db: SQLiteDatabase): Set<String> =
        db.rawQuery("SELECT id FROM photos", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun photo(id: String): Photo? = readableDatabase.rawQuery(
        "SELECT id, url, width, height, taken_at FROM photos WHERE id = ?", arrayOf(id)
    ).use { c ->
        if (c.moveToFirst()) Photo(c.getString(0), c.getString(1), c.getInt(2), c.getInt(3), c.getLong(4))
        else null
    }

    fun seenAt(): Map<String, Long> =
        readableDatabase.rawQuery("SELECT id, seen_at FROM photos WHERE seen_at IS NOT NULL", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getLong(1)) }
        }

    /** Keeps the first time, since Muzei also re-opens old images just to check them. */
    fun markSeen(id: String, time: Long = System.currentTimeMillis()) = writableDatabase.execSQL(
        "UPDATE photos SET seen_at = COALESCE(seen_at, ?), failures = 0 WHERE id = ?", arrayOf<Any>(time, id)
    )

    /** Leaves a broken photo out of this cycle, without it counting as the latest one seen. */
    fun skip(id: String) = markSeen(id, time = 1)

    fun addFailure(id: String): Int {
        writableDatabase.execSQL("UPDATE photos SET failures = failures + 1 WHERE id = ?", arrayOf(id))
        return readableDatabase.rawQuery("SELECT failures FROM photos WHERE id = ?", arrayOf(id))
            .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
    }

    fun clearSeen(except: String? = null) = writableDatabase.execSQL(
        "UPDATE photos SET seen_at = NULL WHERE id <> ?", arrayOf(except.orEmpty())
    )

    fun webUrl(photoId: String): String? {
        val album = albumId ?: return null
        return "https://photos.google.com/share/$album/photo/$photoId" + albumKey?.let { "?key=$it" }.orEmpty()
    }

    companion object {
        @Volatile
        private var instance: PhotoStore? = null

        fun get(context: Context): PhotoStore = instance ?: synchronized(this) {
            instance ?: PhotoStore(context.applicationContext).also { instance = it }
        }
    }
}
