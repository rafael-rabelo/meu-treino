package br.rabelo.meutreino

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Guarda configurações, a última ficha e os treinos ainda não enviados; conversa com o Apps Script. */
class Repo(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("meutreino", Context.MODE_PRIVATE)

    var scriptUrl: String
        get() = prefs.getString("url", "") ?: ""
        set(v) = prefs.edit().putString("url", v.trim()).apply()

    var cachedPayload: String?
        get() = prefs.getString("payload", null)
        set(v) = prefs.edit().putString("payload", v).apply()

    var activeWorkout: String?
        get() = prefs.getString("active", null)
        set(v) = prefs.edit().putString("active", v).apply()

    var lastSync: String
        get() = prefs.getString("lastSync", "") ?: ""
        set(v) = prefs.edit().putString("lastSync", v).apply()

    private fun key(): String = Regex("[?&]key=([^&]+)").find(scriptUrl)?.groupValues?.get(1) ?: ""
    private fun base(): String = scriptUrl.substringBefore('?')

    // ---------- fila de treinos a enviar ----------
    fun pending(): JSONArray = JSONArray(prefs.getString("pending", "[]"))

    fun enqueue(session: JSONObject) {
        val arr = pending()
        val out = JSONArray()
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).optString("id") != session.optString("id")) out.put(arr.getJSONObject(i))
        out.put(session)
        prefs.edit().putString("pending", out.toString()).apply()
    }

    /** Envia os treinos pendentes. Retorna quantos ficaram pendentes. */
    suspend fun flush(): Int = withContext(Dispatchers.IO) {
        val arr = pending()
        if (arr.length() == 0 || scriptUrl.isBlank()) return@withContext arr.length()
        try {
            val body = JSONObject().put("key", key()).put("sessions", arr).toString()
            val resp = JSONObject(httpPost(base(), body))
            if (resp.optBoolean("ok")) {
                prefs.edit().putString("pending", "[]").apply()
                0
            } else arr.length()
        } catch (e: Exception) {
            arr.length()
        }
    }

    suspend fun fetchPayload(): String = withContext(Dispatchers.IO) {
        val url = base() + "?key=" + URLEncoder.encode(key(), "UTF-8") + "&mode=watch&t=" + System.currentTimeMillis()
        val txt = httpGet(url)
        parsePayload(txt) // valida antes de guardar
        cachedPayload = txt
        txt
    }

    // ---------- HTTP (o Apps Script responde com redirecionamento 302) ----------
    private fun read(c: HttpURLConnection): String =
        (if (c.responseCode in 200..299) c.inputStream else c.errorStream ?: c.inputStream)
            .bufferedReader().use(BufferedReader::readText)

    private fun httpGet(url: String): String {
        var u = url
        repeat(5) {
            val c = (URL(u).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15000; readTimeout = 30000
            }
            val code = c.responseCode
            if (code in 300..399) { u = c.getHeaderField("Location"); c.disconnect(); return@repeat }
            return read(c).also { c.disconnect() }
        }
        error("muitos redirecionamentos")
    }

    private fun httpPost(url: String, body: String): String {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            instanceFollowRedirects = false
            doOutput = true
            connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("Content-Type", "text/plain;charset=utf-8")
        }
        c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        if (code in 300..399) {
            val loc = c.getHeaderField("Location"); c.disconnect()
            return httpGet(loc)
        }
        return read(c).also { c.disconnect() }
    }
}
