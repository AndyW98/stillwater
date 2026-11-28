package app.stillwater.ai.keys

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.annotation.VisibleForTesting
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeystore
import java.security.GeneralSecurityException

/** Encrypts API keys at rest. The connection id is bound as associated data, so a blob can't be moved between connections. */
interface AiKeyStore {
    fun encrypt(plain: String, connectionId: String): ByteArray
    fun decrypt(cipher: ByteArray, connectionId: String): String

    /** Irrecoverably drops the key material; previously encrypted keys can no longer be read. */
    fun destroy()
}

/**
 * Tink AES-256-GCM keyset, stored only in encrypted form (wrapped by an Android Keystore master key).
 * There is no cleartext fallback: if the Keystore or the stored keyset can't be used, every call throws
 * [GeneralSecurityException]; [destroy] is the recovery.
 */
class TinkAiKeyStore @VisibleForTesting internal constructor(
    private val prefs: SharedPreferences,
    private val masterAead: () -> Aead,
    private val deleteMasterKey: () -> Unit,
) : AiKeyStore {
    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE),
        masterAead = ::keystoreMasterAead,
        deleteMasterKey = {
            try {
                if (AndroidKeystore.hasKey(MASTER_ALIAS)) AndroidKeystore.deleteKey(MASTER_ALIAS)
            } catch (e: Exception) {
                throw GeneralSecurityException("Could not delete the Android Keystore key", e)
            }
        },
    )

    private var aead: Aead? = null

    private fun aead(): Aead = aead ?: loadOrCreate().also { aead = it }

    private fun loadOrCreate(): Aead {
        AeadConfig.register()
        val master = masterAead()
        val stored = prefs.getString(KEYSET_NAME, null)
        val handle = if (stored == null) {
            KeysetHandle.generateNew(KeyTemplates.get("AES256_GCM")).also {
                val blob = TinkProtoKeysetFormat.serializeEncryptedKeyset(it, master, KEYSET_AD)
                check(prefs.edit().putString(KEYSET_NAME, Base64.encodeToString(blob, Base64.NO_WRAP)).commit()) {
                    "could not persist key set"
                }
            }
        } else {
            val blob = try {
                Base64.decode(stored, Base64.NO_WRAP)
            } catch (e: IllegalArgumentException) {
                throw GeneralSecurityException("stored key set is unreadable", e)
            }
            TinkProtoKeysetFormat.parseEncryptedKeyset(blob, master, KEYSET_AD)
        }
        return handle.getPrimitive(Aead::class.java)
    }

    @Synchronized override fun encrypt(plain: String, connectionId: String): ByteArray =
        aead().encrypt(plain.toByteArray(Charsets.UTF_8), connectionId.toByteArray(Charsets.UTF_8))

    @Synchronized override fun decrypt(cipher: ByteArray, connectionId: String): String =
        String(aead().decrypt(cipher, connectionId.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)

    /** The next use creates a fresh keyset (and master key), so the store keeps working after a wipe. */
    @Synchronized override fun destroy() {
        aead = null
        check(prefs.edit().clear().commit()) { "could not clear key set" }
        deleteMasterKey()
    }

    private companion object {
        const val KEYSET_PREFS = "ai_keyset"
        const val KEYSET_NAME = "ai_keys"
        const val MASTER_ALIAS = "stillwater_ai_master"
        val KEYSET_AD = KEYSET_NAME.toByteArray(Charsets.UTF_8)

        /** Fails closed: any Keystore problem is a [GeneralSecurityException], never a weaker store. */
        fun keystoreMasterAead(): Aead = try {
            if (!AndroidKeystore.hasKey(MASTER_ALIAS)) AndroidKeystore.generateNewAes256GcmKey(MASTER_ALIAS)
            AndroidKeystore.getAead(MASTER_ALIAS)
        } catch (e: Exception) {
            throw GeneralSecurityException("Android Keystore unavailable", e)
        }
    }
}
