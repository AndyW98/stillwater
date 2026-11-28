package app.stillwater.ai

import app.stillwater.ai.data.AiDao
import app.stillwater.ai.keys.AiKeyStore

/** "Delete all AI data": stops in-flight work, empties the AI tables, then destroys the key material. */
class AiDataWiper(
    private val dao: AiDao,
    private val keyStore: AiKeyStore,
    private val cancelActive: () -> Unit,
) {
    suspend fun wipe() {
        cancelActive()
        dao.wipeAll()
        keyStore.destroy()
    }
}
