package app.stillwater.ai.keys

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.google.crypto.tink.integration.android.AndroidKeystore

/** Encrypts API keys at rest. The connection id is bound as associated data, so a blob can't be moved between connections. */
interface AiKeyStore {
    fun encrypt(plain: String, connectionId: String): ByteArray
    fun decrypt(cipher: ByteArray, connectionId: String): String

    /** Irrecoverably drops the key material; previously encrypted keys can no longer be read. */
    fun destroy()
}

/** Tink AES-256-GCM keyset, itself wrapped by an Android Keystore master key. */
class TinkAiKeyStore internal constructor(
    private val aeadFactory: () -> Aead,
    private val clearKeyMaterial: () -> Unit,
) : AiKeyStore {
    constructor(context: Context) : this(
        aeadFactory = { keystoreAead(context.applicationContext) },
        clearKeyMaterial = { clearKeystoreMaterial(context.applicationContext) },
    )

    private var aead: Aead? = null

    @Synchronized private fun aead(): Aead = aead ?: aeadFactory().also { aead = it }

    override fun encrypt(plain: String, connectionId: String): ByteArray =
        aead().encrypt(plain.toByteArray(Charsets.UTF_8), connectionId.toByteArray(Charsets.UTF_8))

    override fun decrypt(cipher: ByteArray, connectionId: String): String =
        String(aead().decrypt(cipher, connectionId.toByteArray(Charsets.UTF_8)), Charsets.UTF_8)

    /** The next use creates a fresh keyset (and master key), so the store keeps working after a wipe. */
    @Synchronized override fun destroy() {
        aead = null
        clearKeyMaterial()
    }

    private companion object {
        const val KEYSET_PREFS = "ai_keyset"
        const val KEYSET_NAME = "ai_keys"
        const val MASTER_ALIAS = "stillwater_ai_master"

        fun keystoreAead(context: Context): Aead {
            AeadConfig.register()
            return AndroidKeysetManager.Builder()
                .withSharedPref(context, KEYSET_NAME, KEYSET_PREFS)
                .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                .withMasterKeyUri("android-keystore://$MASTER_ALIAS")
                .build()
                .keysetHandle
                .getPrimitive(Aead::class.java)
        }

        fun clearKeystoreMaterial(context: Context) {
            context.getSharedPreferences(KEYSET_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
            // Absent alias or an unavailable Keystore: nothing left to delete.
            runCatching { AndroidKeystore.deleteKey(MASTER_ALIAS) }
        }
    }
}
