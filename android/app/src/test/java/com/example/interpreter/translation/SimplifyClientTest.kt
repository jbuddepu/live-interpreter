package com.example.interpreter.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import kotlin.concurrent.thread

class SimplifyClientTest {

    @Test
    fun `falls back to null when server times out past 300ms`() {
        val server = ServerSocket(0)
        val t = thread {
            val socket = server.accept()
            Thread.sleep(500)
            socket.close()
        }
        try {
            val res = SimplifyClient.simplify(
                baseUrl = "http://127.0.0.1:${server.localPort}",
                text = "Hello world",
                appKey = "test-key",
                timeoutMs = 150,
            )
            assertFalse(res.succeeded)
            assertNull(res.simpleText)
        } finally {
            server.close()
            t.join(1_000)
        }
    }

    @Test
    fun `caps input at 500 chars and parses simple_text`() {
        val server = ServerSocket(0)
        var capturedBody = ""
        val t = thread {
            val socket = server.accept()
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            var contentLen = 0
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.lowercase().startsWith("content-length:")) {
                    contentLen = line.substringAfter(":").trim().toInt()
                }
            }
            val chars = CharArray(contentLen)
            reader.read(chars, 0, contentLen)
            capturedBody = String(chars)

            val json = """{"simple_text":"Short text."}"""
            val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${json.length}\r\n\r\n$json"
            socket.getOutputStream().write(resp.toByteArray())
            socket.close()
        }
        try {
            val longInput = "a".repeat(700)
            val res = SimplifyClient.simplify(
                baseUrl = "http://127.0.0.1:${server.localPort}",
                text = longInput,
                appKey = "secret-123",
                timeoutMs = 2_000,
            )
            assertTrue(res.succeeded)
            assertEquals("Short text.", res.simpleText)
            assertTrue(capturedBody.contains("a".repeat(500)))
            assertFalse(capturedBody.contains("a".repeat(501)))
        } finally {
            server.close()
            t.join(1_000)
        }
    }
}
