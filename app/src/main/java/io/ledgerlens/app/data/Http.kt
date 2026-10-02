package io.ledgerlens.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class Http {
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build()
    suspend fun get(url: String, headers: Map<String,String> = emptyMap()) = request(url, null, headers)
    suspend fun post(url: String, body: String, headers: Map<String,String> = emptyMap()) = request(url, body, headers)
    private suspend fun request(url: String, body: String?, headers: Map<String,String>): String = withContext(Dispatchers.IO) {
        require(url.startsWith("https://"))
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        headers.forEach { (key, value) -> builder.header(key, value) }
        if (body != null) builder.post(body.toRequestBody("application/json".toMediaType()))
        client.newCall(builder.build()).execute().use { response ->
            check(response.isSuccessful) { "${response.request.url.host}: HTTP ${response.code}" }
            val payload = response.body ?: error("Empty API response")
            check(payload.contentLength() <= 10_000_000) { "API response too large" }
            payload.string().also { check(it.length <= 10_000_000) }
        }
    }
}
