package com.fatix.faticode

import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.UnknownHostException
import java.net.URL
import org.json.JSONObject

class HttpError(val code: Int, message: String) : Exception(message)

class GitHub(private val token: String) {
    fun bytes(method: String, path: String, body: JSONObject? = null): ByteArray {
        var attempt = 0
        while (true) {
            try {
                return request(method, path, body)
            } catch (e: IOException) {
                // Only retry failures where the request never reached the server.
                if ((e !is UnknownHostException && e !is ConnectException) || ++attempt > 5) throw e
                Thread.sleep(3000L * attempt)
            }
        }
    }

    private fun request(method: String, path: String, body: JSONObject?): ByteArray {
        var url = URL("https://api.github.com$path")
        var auth = true
        repeat(4) {
            val c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.requestMethod = method
            c.setRequestProperty("Accept", "application/vnd.github+json")
            // Redirect targets are signed URLs; the token is never sent to them.
            if (auth) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toString().encodeToByteArray()) }
            }
            val code = c.responseCode
            if (code in 300..399) {
                url = URL(url, c.getHeaderField("Location"))
                auth = false
            } else {
                if (code >= 400) {
                    val detail = c.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
                    throw HttpError(code, "GitHub $code: ${detail.take(300)}")
                }
                return c.inputStream.use { it.readBytes() }
            }
        }
        error("Terlalu banyak redirect")
    }

    fun json(method: String, path: String, body: JSONObject? = null) =
        JSONObject(bytes(method, path, body).decodeToString())
}
