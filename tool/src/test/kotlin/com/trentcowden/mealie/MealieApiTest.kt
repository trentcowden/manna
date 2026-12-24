package com.trentcowden.mealie

import com.trentcowden.mealie.api.MealieApi
import com.trentcowden.mealie.api.MealieException
import com.trentcowden.mealie.api.Session
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.ServerSocket
import java.time.LocalDate
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The real client against a one-shot local server. */
class MealieApiTest {
    /** The last request's first line and body. */
    @Volatile
    private var received = ""

    /** Answers one request with [body] and returns what [call] made of it. */
    private fun <T> withAnswer(contentType: String, body: String, status: String = "200 OK", call: suspend (url: String) -> T): T =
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
                    val sent = ByteArray(length) { input.read().toByte() }
                    received = head.lines().first() + "\n" + sent.decodeToString()
                    val answer = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\n" +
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

    @Test
    fun addingToThePlanSaysDinnerOutLoud() {
        withAnswer("application/json", """{"id":7,"date":"2026-12-25","entryType":"dinner"}""") {
            MealieApi.addToPlan(Session(it, "token"), LocalDate.of(2026, 12, 25), "abc")
        }
        assertEquals(
            "POST /api/households/mealplans HTTP/1.1\n" + """{"date":"2026-12-25","entryType":"dinner","recipeId":"abc"}""",
            received,
        )
    }

    @Test
    fun aServerThatIsDownBehindItsProxyIsSaidPlainly() {
        val error = assertFailsWith<MealieException> {
            withAnswer("text/html", "origin down", status = "530 none") { MealieApi.login(it, "me", "secret") }
        }
        assertEquals("Your Mealie server is down right now. Try again later.", error.message)
    }
}
