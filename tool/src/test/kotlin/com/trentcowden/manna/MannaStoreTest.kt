package com.trentcowden.manna

import com.trentcowden.manna.api.Session
import com.trentcowden.manna.api.SignedOutException
import com.trentcowden.manna.storage.MannaStore
import com.trentcowden.manna.storage.TokenCipher
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MannaStoreTest {
    private class FakeCipher(var keyLost: Boolean = false) : TokenCipher {
        override fun seal(plain: String) = plain.reversed()
        override fun open(sealed: String) = if (keyLost) null else sealed.reversed()
    }

    @Test
    fun aTokenThatCannotBeOpenedIsNotMistakenForSignedOut() {
        val cipher = FakeCipher()
        val dir = createTempDirectory().toFile()
        try {
            MannaStore.useCipherForTest(cipher)
            MannaStore.init(dir)
            assertNull(MannaStore.session())

            MannaStore.save("https://mealie.example.com", "me", "token")
            assertEquals(Session("https://mealie.example.com", "token"), MannaStore.session())

            cipher.keyLost = true
            assertFailsWith<SignedOutException> { MannaStore.session() }

            MannaStore.signOut()
            assertNull(MannaStore.session())
        } finally {
            dir.deleteRecursively()
        }
    }
}
