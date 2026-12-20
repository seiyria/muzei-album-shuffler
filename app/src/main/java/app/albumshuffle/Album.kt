package app.albumshuffle

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLDecoder

data class Photo(val id: String, val url: String, val width: Int, val height: Int, val takenAt: Long)

/**
 * @property complete true if every item Google says is in the album was read. Only then is it
 * safe to treat a photo missing from [photos] as removed from the album.
 */
data class Album(
    val id: String,
    val key: String?,
    val title: String,
    val photos: List<Photo>,
    val complete: Boolean,
)

/** The link is wrong, the album isn't public, or Google changed the page. Retrying won't help. */
class AlbumException(message: String) : Exception(message)

class HttpResult(val finalUrl: String, val body: String)

interface Http {
    @Throws(IOException::class)
    fun get(url: String): HttpResult

    @Throws(IOException::class)
    fun postForm(url: String, form: Map<String, String>): HttpResult
}

/**
 * Reads a publicly shared Google Photos album without an API key or a login.
 *
 * There is no official API for this. The share page embeds the first 300 items and a
 * continuation token, and the rest come from the internal endpoint the page itself calls.
 * Everything that depends on Google's undocumented format is in this class.
 */
class AlbumFetcher(private val http: Http) {

    fun fetch(link: String): Album {
        val page = http.get(link)
        val uri = URI(page.finalUrl)
        if (uri.host != "photos.google.com" || !uri.path.startsWith("/share/")) {
            throw AlbumException("That link doesn't open a public album (it led to ${uri.host}).")
        }
        val id = uri.path.removePrefix("/share/").substringBefore('/')
        val key = uri.rawQuery?.split('&')?.firstOrNull { it.startsWith("key=") }
            ?.let { URLDecoder.decode(it.removePrefix("key="), "UTF-8") }

        val photos = LinkedHashMap<String, Photo>()
        val itemIds = HashSet<String>()
        try {
            var data = embeddedData(page.body)
            val reportedCount = data.optJSONArray(META)?.optInt(META_COUNT, -1) ?: -1
            val session = Session(id, key, config(page.body, "FdrFJe"), config(page.body, "cfb2h"))
            val seenTokens = HashSet<String>()
            while (true) {
                readItems(data.optJSONArray(ITEMS), itemIds, photos)
                val token = if (data.isNull(NEXT_TOKEN)) "" else data.optString(NEXT_TOKEN)
                if (token.isEmpty()) break
                if (!seenTokens.add(token)) throw AlbumException("Google repeated a page of the album.")
                data = nextPage(session, token)
            }
            return Album(id, key, title(page.body), photos.values.toList(), itemIds.size == reportedCount)
        } catch (e: JSONException) {
            throw AlbumException("Couldn't read the album. Google may have changed its page (${e.message}).")
        }
    }

    private class Session(val id: String, val key: String?, val sid: String, val build: String)

    private fun embeddedData(html: String): JSONArray {
        val dataKey = Regex("""'(ds:\d+)'\s*:\s*\{id:'$RPC'""").find(html)?.groupValues?.get(1)
            ?: throw AlbumException("No album found on that page. Is link sharing turned on?")
        val start = html.indexOf("AF_initDataCallback({key: '$dataKey'")
        val dataStart = if (start < 0) -1 else html.indexOf("data:", start)
        val dataEnd = if (dataStart < 0) -1 else html.indexOf(", sideChannel", dataStart)
        if (dataEnd < 0) throw AlbumException("Couldn't read the album. Google may have changed its page.")
        return JSONArray(html.substring(dataStart + "data:".length, dataEnd))
    }

    private fun nextPage(session: Session, token: String): JSONArray {
        val args = JSONArray().put(session.id).put(token).put(JSONObject.NULL)
            .put(session.key ?: JSONObject.NULL)
        val call = JSONArray().put(RPC).put(args.toString()).put(JSONObject.NULL).put("generic")
        val url = "https://photos.google.com/_/PhotosUi/data/batchexecute?rpcids=$RPC" +
            "&source-path=%2Fshare%2F${session.id}&f.sid=${session.sid}&bl=${session.build}&hl=en&rt=c"
        val body = http.postForm(
            url, mapOf("f.req" to JSONArray().put(JSONArray().put(call)).toString())
        ).body
        val line = body.lineSequence().firstOrNull { "\"wrb.fr\"" in it }
            ?: throw AlbumException("Google didn't return the next page of the album.")
        val rows = JSONArray(line)
        for (i in 0 until rows.length()) {
            val row = rows.optJSONArray(i) ?: continue
            if (row.optString(0) == "wrb.fr" && !row.isNull(2)) return JSONArray(row.getString(2))
        }
        throw AlbumException("Google refused to return the next page of the album.")
    }

    private fun readItems(items: JSONArray?, ids: MutableSet<String>, photos: MutableMap<String, Photo>) {
        for (i in 0 until (items?.length() ?: 0)) {
            val item = items!!.getJSONArray(i)
            val id = item.getString(0)
            ids += id
            val isVideo = item.optJSONObject(item.length() - 1)?.has(VIDEO_INFO) == true
            if (isVideo) continue
            val image = item.getJSONArray(1)
            val url = image.getString(0)
            if (!isImageUrl(url)) throw AlbumException("Unexpected image address in the album.")
            photos[id] = Photo(id, url, image.getInt(1), image.getInt(2), item.optLong(2))
        }
    }

    private fun config(html: String, name: String) =
        Regex("\"$name\":\"([^\"]*)\"").find(html)?.groupValues?.get(1).orEmpty()

    private fun title(html: String) = Regex("<title>([^<]*)").find(html)?.groupValues?.get(1)
        ?.removeSuffix(" - Google Photos")
        ?.replace("&quot;", "\"")?.replace("&#39;", "'")
        ?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&amp;", "&")
        ?.trim().orEmpty()

    companion object {
        private const val RPC = "snAcKc"
        private const val ITEMS = 1
        private const val NEXT_TOKEN = 2
        private const val META = 3
        private const val META_COUNT = 21
        private const val VIDEO_INFO = "76647426"

        private val LINK =
            Regex("""https://(photos\.app\.goo\.gl/[\w-]+|photos\.google\.com/share/[^\s"<>]+)""")

        /** Finds an album link in whatever the user pasted, or null if there isn't one. */
        fun findLink(text: String): String? = LINK.find(text)?.value

        fun isImageUrl(url: String): Boolean = try {
            URI(url).let { it.scheme == "https" && it.host.orEmpty().endsWith(".googleusercontent.com") }
        } catch (e: Exception) {
            false
        }
    }
}
