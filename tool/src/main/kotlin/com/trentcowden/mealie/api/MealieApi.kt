package com.trentcowden.mealie.api

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** A failure worth showing to the user, already phrased for them. */
open class MealieException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The stored sign-in was rejected: the user has to sign in again. */
class SignedOutException : MealieException("Signed out. Sign in again in Settings.")

/** A signed-in server: where to talk to and the token to send. */
data class Session(val serverUrl: String, val token: String)

/** The app's client, on OkHttp. */
object MealieApi : MealieClient(OkHttp.create())

/**
 * Mealie client (Mealie 3.x). Logs in with username and password for an API token, then
 * reads meal plans and recipes. The only thing it ever writes is a new meal plan entry.
 * Talks only to the server the user typed in.
 */
open class MealieClient(engine: HttpClientEngine) {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    private val client = HttpClient(engine) {
        install(ContentNegotiation) { json(json) }
        install(HttpTimeout) {
            connectTimeoutMillis = 10_000
            requestTimeoutMillis = 30_000
            socketTimeoutMillis = 30_000
        }
        expectSuccess = false
    }

    /** Exchanges a username and password for a long-lived API token. */
    suspend fun login(serverUrl: String, username: String, password: String): String {
        val base = normalizeServerUrl(serverUrl)
        val response = network {
            client.submitForm(
                url = "$base/api/auth/token",
                formParameters = parameters {
                    append("username", username)
                    append("password", password)
                    // Ask for the long-lived token. Servers with the default 48 h token
                    // time would otherwise sign the phone out every couple of days.
                    append("remember_me", "true")
                },
            )
        }
        if (response.status == HttpStatusCode.Unauthorized || response.status == HttpStatusCode.Forbidden) {
            throw MealieException("Wrong username or password.")
        }
        requireOk(response)
        val token = decode<TokenResponse>(response).accessToken
        if (token.isBlank()) throw MealieException("The server didn't return a token.")
        return token
    }

    /** Meal plan entries whose date falls between [start] and [end], both inclusive. */
    suspend fun mealPlan(session: Session, start: LocalDate, end: LocalDate): List<PlanEntry> =
        allPages { page ->
            get<Page<PlanEntry>>(
                session, "/api/households/mealplans",
                "start_date" to start.toString(),
                "end_date" to end.toString(),
                "page" to page.toString(),
                "perPage" to "100",
            )
        }

    /** Recipes whose name or content matches [search] (all recipes when blank), sorted by name. */
    suspend fun recipes(session: Session, search: String = ""): List<RecipeSummary> =
        allPages { page ->
            get<Page<RecipeSummary>>(
                session, "/api/recipes",
                "search" to search.trim(),
                "orderBy" to "name",
                "orderDirection" to "asc",
                "page" to page.toString(),
                "perPage" to "100",
            )
        }

    /** One recipe with its ingredients and steps. */
    suspend fun recipe(session: Session, slug: String): Recipe =
        get(session, "/api/recipes/${slug.encodeURLPathPart()}")

    /** Plans a recipe as dinner on [date]. */
    suspend fun addToPlan(session: Session, date: LocalDate, recipeId: String) {
        val response = network {
            client.post("${session.serverUrl}/api/households/mealplans") {
                header("Authorization", "Bearer ${session.token}")
                contentType(ContentType.Application.Json)
                setBody(NewPlanEntry(date = date.toString(), entryType = "dinner", recipeId = recipeId))
            }
        }
        if (response.status == HttpStatusCode.Unauthorized) throw SignedOutException()
        requireOk(response)
        // A web page can answer 200 too. Only Mealie sends the new entry back.
        decode<PlanEntry>(response)
    }

    private suspend inline fun <reified T> get(
        session: Session,
        path: String,
        vararg params: Pair<String, String>,
    ): T {
        val response = network {
            client.get("${session.serverUrl}$path") {
                header("Authorization", "Bearer ${session.token}")
                params.forEach { (key, value) -> parameter(key, value) }
            }
        }
        if (response.status == HttpStatusCode.Unauthorized) throw SignedOutException()
        requireOk(response)
        return decode(response)
    }

    /** Fetches every page of a list endpoint. Capped so a bad server can't loop forever. */
    private suspend fun <T> allPages(fetch: suspend (page: Int) -> Page<T>): List<T> {
        val items = mutableListOf<T>()
        var page = 1
        while (true) {
            val result = fetch(page)
            items += result.items
            if (page >= result.totalPages || page >= MAX_PAGES) return items
            page++
        }
    }

    private suspend fun network(block: suspend () -> HttpResponse): HttpResponse = try {
        block()
    } catch (e: MealieException) {
        throw e
    } catch (e: Exception) {
        throw MealieException("Couldn't reach your Mealie server. Check the address and your connection.", e)
    }

    /** The body as [T]. A web page or other non-Mealie answer gets a message that makes sense to the user. */
    private suspend inline fun <reified T> decode(response: HttpResponse): T = try {
        response.body()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw MealieException("That address didn't answer like a Mealie server. Check the address.", e)
    }

    private fun requireOk(response: HttpResponse) {
        if (!response.status.isSuccess()) {
            // 502 and up come from whatever sits in front of Mealie (a proxy or tunnel) when it's down.
            if (response.status.value >= 502) throw MealieException("Your Mealie server is down right now. Try again later.")
            throw MealieException("Mealie returned HTTP ${response.status.value}.")
        }
    }

    companion object {
        private const val MAX_PAGES = 50

        /** "192.168.1.5:9925" becomes "http://192.168.1.5:9925"; trims stray slashes. */
        fun normalizeServerUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) throw MealieException("Enter your server address.")
            return if (trimmed.contains("://")) trimmed else "http://$trimmed"
        }
    }
}
