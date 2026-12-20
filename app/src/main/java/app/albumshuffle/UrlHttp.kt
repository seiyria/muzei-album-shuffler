package app.albumshuffle

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class HttpStatusException(val code: Int) : IOException("HTTP $code")

object UrlHttp : Http {
    // The page format was only checked with a desktop browser's user agent.
    private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
        "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36"

    override fun get(url: String) = read(open(url))

    override fun postForm(url: String, form: Map<String, String>): HttpResult {
        val connection = open(url)
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
        val body = form.entries.joinToString("&") { (k, v) ->
            URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
        }
        connection.outputStream.use { it.write(body.toByteArray()) }
        return read(connection)
    }

    /** The caller must close the stream. */
    fun openImage(url: String): InputStream {
        val connection = open(url)
        val code = connection.responseCode
        if (code != 200) {
            connection.disconnect()
            throw HttpStatusException(code)
        }
        return connection.inputStream
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 20_000
        setRequestProperty("User-Agent", USER_AGENT)
        setRequestProperty("Accept-Language", "en")
    }

    private fun read(connection: HttpURLConnection): HttpResult = try {
        val code = connection.responseCode
        if (code != 200) throw HttpStatusException(code)
        val body = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        HttpResult(connection.url.toString(), body)
    } finally {
        connection.disconnect()
    }
}
