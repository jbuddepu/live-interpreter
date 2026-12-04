package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

class TokenClientHeaderTest {

    @Test
    fun `attaches X-App-Key header on GET token`() {
        val server = ServerSocket(0)
        val headers = mutableListOf<String>()
        val t = thread {
            val socket = server.accept()
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                headers.add(line)
            }
            val json = """{"token":"eyJtest","region":"eastasia","expires_in":540}"""
            val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.length}\r\n\r\n$json"
            socket.getOutputStream().write(resp.toByteArray())
            socket.close()
        }
        try {
            val result = TokenClient.fetchToken(
                baseUrl = "http://127.0.0.1:${server.localPort}",
                appKey = "my-secret-app-key",
            )
            assertTrue(result.isSuccess)
            assertEquals("eastasia", result.getOrThrow().region)
            assertTrue(headers.any { it.equals("X-App-Key: my-secret-app-key", ignoreCase = true) })
        } finally {
            server.close()
            t.join(1_000)
        }
    }
}
