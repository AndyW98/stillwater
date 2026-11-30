package app.stillwater.ai

import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiProviderType
import app.stillwater.ai.keys.AiKeyStore
import app.stillwater.ai.provider.AiProvider
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.ai.provider.OpenAiCompatibleProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.security.GeneralSecurityException

/** Gates provider creation and owns the lifetime of every model request. */
class AiClient(private val settings: AiSettings, private val buildProvider: (AiConnectionEntity) -> AiProvider) {
    constructor(
        settings: AiSettings,
        http: OkHttpClient,
        keys: AiKeyStore,
        localProvider: () -> AiProvider = { throw AiProviderException("On-device chat is unavailable.") },
    ) : this(settings, { connection ->
        when (connection.providerType) {
            AiProviderType.ON_DEVICE -> localProvider()
            AiProviderType.OPENAI_COMPATIBLE -> OpenAiCompatibleProvider(http, connection.baseUrl) {
                connection.encryptedKey?.let { useAiKey { keys.decrypt(it, connection.id) } }
            }
        }
    })

    private val lock = Any()
    private val maintenance = Mutex()
    private val active = mutableSetOf<Job>()
    private var paused = false

    init {
        settings.onDisabled { cancelRequests() }
    }

    val enabled: Boolean get() = settings.enabled.value

    fun provider(connection: AiConnectionEntity): AiProvider? =
        if (synchronized(lock) { enabled && !paused }) buildProvider(connection) else null

    suspend fun <T> request(block: suspend () -> T): T? = coroutineScope {
        val job = coroutineContext[Job]!!
        val allowed = synchronized(lock) { enabled && !paused && active.add(job) }
        if (!allowed) return@coroutineScope null
        try {
            ensureActive()
            block()
        } finally {
            synchronized(lock) { active.remove(job) }
        }
    }

    private fun cancelRequests(): List<Job> =
        synchronized(lock) { active.toList() }.also { jobs -> jobs.forEach { it.cancel() } }

    suspend fun cancelActive() = cancelRequests().joinAll()

    suspend fun <T> withoutRequests(operation: suspend () -> T): T = maintenance.withLock {
        synchronized(lock) { paused = true }
        try {
            cancelActive()
            operation()
        } finally {
            synchronized(lock) { paused = false }
        }
    }
}

class AiKeyException(message: String, val canReset: Boolean) : Exception(message)

internal inline fun <T> useAiKey(operation: () -> T): T = try {
    operation()
} catch (_: GeneralSecurityException) {
    throw AiKeyException("Saved keys can no longer be read on this device. Re-enter your API keys.", canReset = true)
} catch (_: IllegalStateException) {
    throw AiKeyException("Couldn't save or read the API key on this device.", canReset = false)
}
