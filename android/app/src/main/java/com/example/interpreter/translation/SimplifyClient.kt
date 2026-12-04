package com.example.interpreter.translation

import android.util.Log
import com.example.interpreter.BuildConfig
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class SimplifyResult(
    val simpleText: String?,
    val latencyMs: Long,
    val succeeded: Boolean,
)

object SimplifyClient {
    private const val TAG = "InterpreterSimplify"
    private const val MAX_INPUT_CHARS = 500
    private const val TIMEOUT_MS = 3_000

    fun simplify(
        baseUrl: String,
        text: String,
        appKey: String = BuildConfig.APP_API_KEY,
        timeoutMs: Int = TIMEOUT_MS,
    ): SimplifyResult {
        val trimmed = text.trim().take(MAX_INPUT_CHARS)
        if (trimmed.isEmpty()) {
            return SimplifyResult(simpleText = null, latencyMs = 0L, succeeded = false)
        }
        val startMs = System.currentTimeMillis()
        return try {
            val cleanBase = baseUrl.trim().trimEnd('/')
            val url = URL("$cleanBase/simplify")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json")
                if (appKey.isNotBlank()) {
                    setRequestProperty("X-App-Key", appKey)
                }
            }
            try {
                val payload = JSONObject().put("text", trimmed).toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload)
                }
                val code = conn.responseCode
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
                if (code !in 200..299) {
                    Log.w(TAG, "Simplify HTTP $code in ${elapsed}ms")
                    return SimplifyResult(simpleText = null, latencyMs = elapsed, succeeded = false)
                }
                val body = conn.inputStream.use { BufferedReader(InputStreamReader(it)).readText() }
                val simple = JSONObject(body).optString("simple_text", "").trim()
                Log.i(TAG, "Simplify ok in ${elapsed}ms (len=${simple.length})")
                if (simple.isNotBlank()) {
                    SimplifyResult(simpleText = simple, latencyMs = elapsed, succeeded = true)
                } else {
                    SimplifyResult(simpleText = null, latencyMs = elapsed, succeeded = false)
                }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
            Log.w(TAG, "Simplify failed in ${elapsed}ms: ${e.message}")
            SimplifyResult(simpleText = null, latencyMs = elapsed, succeeded = false)
        }
    }
}
