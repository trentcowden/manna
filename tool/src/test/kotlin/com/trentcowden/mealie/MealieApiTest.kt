package com.trentcowden.mealie

import com.trentcowden.mealie.api.MealieApi
import com.trentcowden.mealie.api.MealieException
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The real client against a one-shot local server. */
class MealieApiTest {
    /** Answers one request with [body] and returns what [call] made of it. */
    private fun <T> withAnswer(contentType: String, body: String, call: suspend (url: String) -> T): T =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            thread(isDaemon = true) {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val byte = input.read()
                        if (byte < 0) break
                        head.append(byte.toChar())
                    }
                    val length = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    repeat(length) { input.read() }
                    val answer = "HTTP/1.1 200 OK\r\nContent-Type: $contentType\r\n" +
                        "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    socket.getOutputStream().apply { write(answer.toByteArray()); flush() }
                }
            }
            runBlocking { call("http://127.0.0.1:${server.localPort}") }
        }

    @Test
    fun signingInReturnsTheToken() {
        val token = withAnswer("application/json", """{"access_token":"abc","token_type":"bearer"}""") {
            MealieApi.login(it, "me", "secret")
        }
        assertEquals("abc", token)
    }

    @Test
    fun aWebPageInsteadOfMealieGetsAPlainMessage() {
        val error = assertFailsWith<MealieException> {
            withAnswer("text/html", "<html>hi</html>") { MealieApi.login(it, "me", "secret") }
        }
        assertEquals("That address didn't answer like a Mealie server. Check the address.", error.message)
    }
}
