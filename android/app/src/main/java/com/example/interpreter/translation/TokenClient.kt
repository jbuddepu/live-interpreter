package com.example.interpreter.translation

import com.example.interpreter.BuildConfig
import com.example.interpreter.audio.AudioLogger
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class SpeechTokenResponse(
    val token: String,
    val region: String,
    val expiresInSec: Int,
)

object TokenClient {
    fun fetchToken(
        baseUrl: String,
        appKey: String = BuildConfig.APP_API_KEY,
    ): Result<SpeechTokenResponse> {
        return runCatching {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val url = URL("$cleanBase/token")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                if (appKey.isNotBlank()) {
                    setRequestProperty("X-App-Key", appKey)
                }
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { BufferedReader(InputStreamReader(it)).readText() }.orEmpty()
                if (code !in 200..299) {
                    throw IllegalStateException("HTTP $code from /token: $body")
                }
                val json = JSONObject(body)
                val token = json.getString("token")
                val region = json.getString("region")
                val expiresIn = json.optInt("expires_in", 540)
                val prefix = token.take(6)
                AudioLogger.i("Token fetched: prefix=$prefix... region=$region expiresIn=${expiresIn}s")
                SpeechTokenResponse(token = token, region = region, expiresInSec = expiresIn)
            } finally {
                conn.disconnect()
            }
        }
    }
}
