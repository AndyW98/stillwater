package app.stillwater.ai

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import app.stillwater.ai.keys.TinkAiKeyStore
import com.google.crypto.tink.Aead
import com.google.crypto.tink.InsecureSecretKeyAccess
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.GeneralSecurityException

/** The Android Keystore itself is verified on device only; here the master Aead comes from an in-memory keyset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AiKeyStoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private fun keysetPrefs() = context.getSharedPreferences("ai_keyset", Context.MODE_PRIVATE)

    private fun inMemoryHandle(): KeysetHandle {
        AeadConfig.register()
        return KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM"))
    }

    private val master: Aead by lazy { inMemoryHandle().getPrimitive(Aead::class.java) }

    private fun store(prefs: SharedPreferences = keysetPrefs(), onDeleteMaster: () -> Unit = {}) =
        TinkAiKeyStore(prefs, masterAead = { master }, deleteMasterKey = onDeleteMaster)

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

    @Test fun keysetSurvivesRestartButIsNotStoredInCleartext() {
        val cipher = store().encrypt("sk", "c1")
        assertEquals("sk", store().decrypt(cipher, "c1")) // a new instance reads the stored, encrypted keyset
        val stored = Base64.decode(keysetPrefs().getString("ai_keys", null), Base64.NO_WRAP)
        assertThrows(GeneralSecurityException::class.java) {
            TinkProtoKeysetFormat.parseKeyset(stored, InsecureSecretKeyAccess.get())
        }
    }

    @Test fun refusesACleartextKeysetInPrefs() {
        val clear = TinkProtoKeysetFormat.serializeKeyset(inMemoryHandle(), InsecureSecretKeyAccess.get())
        keysetPrefs().edit().putString("ai_keys", Base64.encodeToString(clear, Base64.NO_WRAP)).commit()
        assertThrows(GeneralSecurityException::class.java) { store().encrypt("sk", "c1") }
        assertEquals(Base64.encodeToString(clear, Base64.NO_WRAP), keysetPrefs().getString("ai_keys", null)) // untouched
    }

    @Test fun refusesGarbageInPrefs() {
        keysetPrefs().edit().putString("ai_keys", "%%not base64%%").commit()
        assertThrows(GeneralSecurityException::class.java) { store().encrypt("sk", "c1") }
    }

    @Test fun destroyClearsPrefsDeletesMasterAndNextUseGetsAFreshKey() {
        var deleted = 0
        val s = store(onDeleteMaster = { deleted++ })
        val old = s.encrypt("sk", "c1")
        s.destroy()
        assertEquals(1, deleted)
        assertEquals(emptyMap<String, Any?>(), keysetPrefs().all)
        assertThrows(GeneralSecurityException::class.java) { s.decrypt(old, "c1") }
        assertEquals("sk2", s.decrypt(s.encrypt("sk2", "c1"), "c1"))
    }

    @Test fun failsClosedWhenKeystoreIsUnavailable() {
        // Robolectric has no AndroidKeyStore provider, so this is the "Keystore broken" path.
        assertThrows(GeneralSecurityException::class.java) { TinkAiKeyStore(context).encrypt("sk", "c1") }
        assertEquals(emptyMap<String, Any?>(), keysetPrefs().all)
    }

    @Test fun destroyClearsKeysetPrefs() {
        keysetPrefs().edit().putString("ai_keys", "x").commit()
        TinkAiKeyStore(context).destroy()
        assertEquals(emptyMap<String, Any?>(), keysetPrefs().all)
    }
}
