package com.trentcowden.mealie.storage

import com.trentcowden.mealie.api.Session
import com.trentcowden.mealie.api.SignedOutException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** What's kept between launches. The password is never stored, only the API token it bought. */
@Serializable
data class SignIn(
    val serverUrl: String,
    val username: String,
    /** Sealed by [TokenCipher]; see [MealieStore.session] for the usable form. */
    val sealedToken: String,
)

/**
 * The one saved sign-in, in a file in the app's private storage. Process-wide, so every
 * screen shares it. Call [init] before reading.
 */
object MealieStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val _signIn = MutableStateFlow<SignIn?>(null)
    val signIn: StateFlow<SignIn?> = _signIn.asStateFlow()

    private var file: File? = null
    private var cipher: TokenCipher = KeystoreTokenCipher()

    fun init(filesDir: File) {
        if (file != null) return
        val target = File(filesDir, "mealie-sign-in.json")
        file = target
        _signIn.value = runCatching { json.decodeFromString<SignIn>(target.readText()) }.getOrNull()
    }

    /**
     * The signed-in session, or null when signed out. Throws [SignedOutException] when the
     * stored token can't be opened, so the user is asked to sign in again.
     */
    fun session(): Session? {
        val saved = _signIn.value ?: return null
        val token = cipher.open(saved.sealedToken) ?: throw SignedOutException()
        return Session(serverUrl = saved.serverUrl, token = token)
    }

    fun save(serverUrl: String, username: String, token: String) {
        val saved = SignIn(serverUrl = serverUrl, username = username, sealedToken = cipher.seal(token))
        file?.let { writeAtomically(it, json.encodeToString(SignIn.serializer(), saved)) }
        _signIn.value = saved
    }

    fun signOut() {
        file?.delete()
        _signIn.value = null
    }

    /** Writes a temp file and renames it over [target], so a crash mid-write can't leave half a file. */
    private fun writeAtomically(target: File, text: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        temp.writeText(text)
        if (!temp.renameTo(target)) {
            target.delete()
            temp.renameTo(target)
        }
    }

    /** Swaps the sealing for tests (no Android Keystore on the JVM). */
    internal fun useCipherForTest(replacement: TokenCipher) {
        cipher = replacement
    }
}
