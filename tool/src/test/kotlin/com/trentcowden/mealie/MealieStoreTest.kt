package com.trentcowden.mealie

import com.trentcowden.mealie.api.Session
import com.trentcowden.mealie.api.SignedOutException
import com.trentcowden.mealie.storage.MealieStore
import com.trentcowden.mealie.storage.TokenCipher
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MealieStoreTest {
    private class FakeCipher(var keyLost: Boolean = false) : TokenCipher {
        override fun seal(plain: String) = plain.reversed()
        override fun open(sealed: String) = if (keyLost) null else sealed.reversed()
    }

    @Test
    fun aTokenThatCannotBeOpenedIsNotMistakenForSignedOut() {
        val cipher = FakeCipher()
        val dir = createTempDirectory().toFile()
        try {
            MealieStore.useCipherForTest(cipher)
            MealieStore.init(dir)
            assertNull(MealieStore.session())

            MealieStore.save("https://mealie.example.com", "me", "token")
            assertEquals(Session("https://mealie.example.com", "token"), MealieStore.session())

            cipher.keyLost = true
            assertFailsWith<SignedOutException> { MealieStore.session() }

            MealieStore.signOut()
            assertNull(MealieStore.session())
        } finally {
            dir.deleteRecursively()
        }
    }
}
