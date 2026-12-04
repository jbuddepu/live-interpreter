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
        azureKey: String = BuildConfig.AZURE_SPEECH_KEY,
        azureRegion: String = BuildConfig.AZURE_SPEECH_REGION,
    ): Result<SpeechTokenResponse> {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val isDefaultLocalhost = cleanBase.isBlank() ||
            cleanBase == "http://127.0.0.1:8000" ||
            cleanBase == "http://localhost:8000"

        if (azureKey.isNotBlank() && azureRegion.isNotBlank() && isDefaultLocalhost) {
            return fetchDirectAzureToken(azureKey, azureRegion)
        }

        val backendRes = fetchFromBackend(cleanBase, appKey)
        if (backendRes.isSuccess) return backendRes
        if (azureKey.isNotBlank() && azureRegion.isNotBlank()) {
            return fetchDirectAzureToken(azureKey, azureRegion)
        }
        return backendRes
    }

    private fun fetchDirectAzureToken(
        azureKey: String,
        azureRegion: String,
    ): Result<SpeechTokenResponse> {
        return runCatching {
            val url = URL("https://$azureRegion.api.cognitive.microsoft.com/sts/v1.0/issueToken")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                setFixedLengthStreamingMode(0)
                setRequestProperty("Ocp-Apim-Subscription-Key", azureKey)
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            try {
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.use { BufferedReader(InputStreamReader(it)).readText() }.orEmpty().trim()
                if (code !in 200..299 || body.isBlank()) {
                    throw IllegalStateException("HTTP $code from Azure STS: $body")
                }
                AudioLogger.i("Direct Azure token fetched: prefix=${body.take(6)}... region=$azureRegion expiresIn=540s")
                SpeechTokenResponse(token = body, region = azureRegion, expiresInSec = 540)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun fetchFromBackend(
        cleanBase: String,
        appKey: String,
    ): Result<SpeechTokenResponse> {
        return runCatching {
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
