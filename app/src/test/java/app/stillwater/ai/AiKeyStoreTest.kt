package app.stillwater.ai

import app.stillwater.ai.keys.TinkAiKeyStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.aead.AeadConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException

/** The Android Keystore itself is verified on device only; here the Aead comes from an in-memory keyset. */
class AiKeyStoreTest {
    private fun inMemoryAead(): Aead {
        AeadConfig.register()
        return KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).getPrimitive(Aead::class.java)
    }

    private fun store() = TinkAiKeyStore(aeadFactory = ::inMemoryAead, clearKeyMaterial = {})

    @Test fun roundTrips() {
        val s = store()
        assertEquals("sk-secret", s.decrypt(s.encrypt("sk-secret", "c1"), "c1"))
    }

    @Test fun ciphertextIsNotPlaintext() {
        val cipher = store().encrypt("sk-secret", "c1")
        assertFalse(String(cipher, Charsets.ISO_8859_1).contains("sk-secret"))
        assertFalse(cipher.contentEquals("sk-secret".toByteArray()))
    }

    @Test fun decryptWithAnotherConnectionIdFails() {
        val s = store()
        val cipher = s.encrypt("sk-secret", "c1")
        assertThrows(GeneralSecurityException::class.java) { s.decrypt(cipher, "c2") }
    }

    @Test fun destroyClearsKeyMaterialAndNextUseGetsAFreshKey() {
        var cleared = 0
        val s = TinkAiKeyStore(aeadFactory = ::inMemoryAead, clearKeyMaterial = { cleared++ })
        val old = s.encrypt("sk", "c1")
        s.destroy()
        assertEquals(1, cleared)
        assertThrows(GeneralSecurityException::class.java) { s.decrypt(old, "c1") }
        assertEquals("sk2", s.decrypt(s.encrypt("sk2", "c1"), "c1"))
    }
}
