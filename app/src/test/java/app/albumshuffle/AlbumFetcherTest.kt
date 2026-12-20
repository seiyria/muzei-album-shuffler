package app.albumshuffle

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class AlbumFetcherTest {
    private fun item(id: String, video: Boolean = false) =
        """["$id",["https://lh3.googleusercontent.com/pw/$id",720,1280],1577893063000,"x",0,0,["o"],[],2,""" +
            (if (video) """{"76647426":[1]}""" else """{"15":[1]}""") + "]"

    private fun data(items: List<String>, next: String?, count: Int): String {
        val meta = List(21) { "null" } + "$count"
        return """[null,[${items.joinToString(",")}],${next?.let { "\"$it\"" } ?: "null"},[${meta.joinToString(",")}]]"""
    }

    private fun page(data: String) = """<title>Cats &amp; Dogs - Google Photos</title>
        <script>{"FdrFJe":"-12","cfb2h":"build"}</script>
        <script>var r = {'ds:0' : {id:'other',request:[]},'ds:1' : {id:'snAcKc',request:["ALB"]}};</script>
        <script>AF_initDataCallback({key: 'ds:0', hash: '1', data:[], sideChannel: {}});</script>
        <script>AF_initDataCallback({key: 'ds:1', hash: '2', data:$data, sideChannel: {}});</script>"""

    private class FakeHttp(
        val html: String,
        val pages: Map<String, String> = emptyMap(),
        val finalUrl: String = "https://photos.google.com/share/ALB?key=K%3D",
    ) : Http {
        val keys = mutableListOf<String>()
        override fun get(url: String) = HttpResult(finalUrl, html)
        override fun postForm(url: String, form: Map<String, String>): HttpResult {
            val call = JSONArray(form.getValue("f.req")).getJSONArray(0).getJSONArray(0)
            val args = JSONArray(call.getString(1))
            keys += args.getString(3)
            val row = JSONArray().put("wrb.fr").put("snAcKc").put(pages[args.getString(1)])
            return HttpResult(url, ")]}'\n\n123\n${JSONArray().put(row)}\n25\n[[\"e\",4]]")
        }
    }

    @Test
    fun readsEveryPageAndSkipsVideos() {
        val http = FakeHttp(
            page(data(listOf(item("a"), item("v", video = true)), "t1", 4)),
            mapOf("t1" to data(listOf(item("b")), "t2", 4), "t2" to data(listOf(item("c")), null, 4)),
        )
        val album = AlbumFetcher(http).fetch("link")
        assertEquals(listOf("a", "b", "c"), album.photos.map { it.id })
        assertEquals(Photo("a", "https://lh3.googleusercontent.com/pw/a", 720, 1280, 1577893063000), album.photos[0])
        assertEquals("Cats & Dogs", album.title)
        assertEquals("ALB", album.id)
        assertEquals(listOf("K=", "K="), http.keys)
        assertTrue(album.complete)
    }

    @Test
    fun shortAlbumIsNotComplete() {
        assertFalse(AlbumFetcher(FakeHttp(page(data(listOf(item("a")), null, 2)))).fetch("link").complete)
    }

    @Test
    fun missingPageIsAnErrorRatherThanAPartialAlbum() {
        val http = FakeHttp(page(data(listOf(item("a")), "lost", 2)))
        assertThrows(AlbumException::class.java) { AlbumFetcher(http).fetch("link") }
    }

    @Test
    fun rejectsPagesThatAreNotAlbums() {
        for (http in listOf(
            FakeHttp("<html/>", finalUrl = "https://consent.google.com/x"),
            FakeHttp("<html/>"),
            FakeHttp(page("[oops")),
        )) assertThrows(AlbumException::class.java) { AlbumFetcher(http).fetch("link") }
    }

    @Test
    fun findsLinks() {
        assertEquals("https://photos.app.goo.gl/Ab-1", AlbumFetcher.findLink(" My album https://photos.app.goo.gl/Ab-1 "))
        assertEquals("https://photos.google.com/share/A?key=b", AlbumFetcher.findLink("https://photos.google.com/share/A?key=b"))
        assertNull(AlbumFetcher.findLink("https://photos.app.goo.gl.evil.com/x"))
        assertNull(AlbumFetcher.findLink("http://example.com"))
        assertFalse(AlbumFetcher.isImageUrl("https://googleusercontent.com.evil.com/x"))
    }

    @Test
    fun sizesImagesToCoverTheScreen() {
        assertEquals("=w720-h1280", coverSize(Photo("", "", 720, 1280, 0), 1080, 2400))
        assertEquals("=w3200-h2400", coverSize(Photo("", "", 4000, 3000, 0), 1080, 2400))
    }

    /** Set ALBUM_URL to check the parser against a real album. */
    @Test
    fun readsLiveAlbum() {
        val link = System.getenv("ALBUM_URL")
        assumeTrue(!link.isNullOrEmpty())
        val album = AlbumFetcher(UrlHttp).fetch(link!!)
        println("LIVE title=${album.title} photos=${album.photos.size} complete=${album.complete}")
        assertTrue(album.complete)
        UrlHttp.openImage(album.photos.last().url + "=w720-h1280").use { assertTrue(it.readBytes().size > 1000) }
    }
}
