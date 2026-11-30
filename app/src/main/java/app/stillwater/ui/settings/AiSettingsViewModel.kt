package app.stillwater.ui.settings

import androidx.lifecycle.ViewModel
import app.stillwater.ai.AiClient
import app.stillwater.ai.AiDataWiper
import app.stillwater.ai.AiKeyException
import app.stillwater.ai.AiSettings
import app.stillwater.ai.actions.AiActionRegistry
import app.stillwater.ai.data.AiApprovalEntity
import app.stillwater.ai.data.AiConnectionEntity
import app.stillwater.ai.data.AiDao
import app.stillwater.ai.data.AiProviderType
import app.stillwater.ai.data.AiRole
import app.stillwater.ai.data.AiTier
import app.stillwater.ai.data.AiSiteRuleEntity
import app.stillwater.ai.browser.BrowserAction
import app.stillwater.ai.browser.BrowserCapability
import app.stillwater.ai.browser.SiteRules
import app.stillwater.ai.keys.AiKeyStore
import app.stillwater.ai.provider.AiEvent
import app.stillwater.ai.provider.AiMessage
import app.stillwater.ai.provider.AiProviderException
import app.stillwater.ai.provider.AiRequest
import app.stillwater.ai.provider.LOCAL_CONTEXT_TOKENS
import app.stillwater.ai.models.UseCase
import app.stillwater.ai.useAiKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import java.util.UUID

/** Draft is held in memory by the editor. A blank new key leaves the encrypted key alone. */
internal data class AiConnectionDraft(
    val id: String? = null,
    val name: String = "",
    val baseUrl: String = "",
    val model: String = "",
    val contextWindow: String = "",
    val newKey: String = "",
    val removeKey: Boolean = false,
    val canSeeImages: Boolean = false,
    val canUseTools: Boolean = true,
    val makeDefault: Boolean = false,
    val providerType: AiProviderType = AiProviderType.OPENAI_COMPATIBLE,
) {
    override fun toString(): String = "AiConnectionDraft(id=$id)"
}

internal sealed interface AiSettingsResult<out T> {
    data class Success<T>(val value: T) : AiSettingsResult<T>
    data class Error(val message: String, val canResetKeys: Boolean = false) : AiSettingsResult<Nothing>
}

internal class AiSettingsViewModel(
    private val settings: AiSettings,
    private val dao: AiDao,
    private val keys: AiKeyStore,
    private val client: AiClient,
    private val wiper: AiDataWiper,
    private val registry: AiActionRegistry,
) : ViewModel() {
    val enabled = settings.enabled
    val customInstructions = settings.customInstructions
    val speech = settings.speech
    fun setSpeech(value: app.stillwater.ai.speech.SpeechSettings) = settings.setSpeech(value)
    val connections = dao.observeConnections()
    val actions: List<app.stillwater.ai.actions.AiAction> get() = registry.actions.filterNot { it is BrowserAction }
    val approvals = dao.observeApprovals()
    val siteRules = dao.observeSiteRules()

    fun turnOn() = settings.setEnabled(true)
    fun setInstructions(text: String) = settings.setCustomInstructions(text)

    suspend fun turnOff(delete: Boolean): AiSettingsResult<Unit> {
        settings.setEnabled(false)
        return if (delete) deleteAll() else AiSettingsResult.Success(Unit)
    }

    suspend fun deleteAll() = report {
        withContext(Dispatchers.IO + NonCancellable) {
            wiper.wipe()
            settings.setCustomInstructions("")
            settings.setBrowserHomePage("")
            settings.setSpeech(app.stillwater.ai.speech.SpeechSettings())
        }
    }

    suspend fun resetKeys() = report {
        withContext(Dispatchers.IO) {
            client.withoutRequests {
                if (!client.enabled) throw AiProviderException(OFF)
                withContext(NonCancellable) {
                    useAiKey { keys.destroy() }
                    dao.clearSavedKeys()
                }
            }
        }
    }

    suspend fun setTier(actionId: String, tier: AiTier) = enabledOperation {
        dao.setApproval(AiApprovalEntity(actionId, tier))
    }

    suspend fun saveSiteRule(input: String, capability: BrowserCapability, tier: AiTier) = enabledOperation {
        val host = SiteRules.normalizeHost(input) ?: throw AiProviderException("Enter a valid site address.")
        dao.setSiteRule(AiSiteRuleEntity(host, capability.id, tier))
    }

    suspend fun deleteSiteRule(rule: AiSiteRuleEntity) = enabledOperation {
        dao.deleteSiteRule(rule.host, rule.capability)
    }

    suspend fun deleteConnection(id: String) = enabledOperation { dao.deleteAndRepairDefault(id) }

    suspend fun save(draft: AiConnectionDraft) = enabledOperation {
        if (draft.name.isBlank()) throw AiProviderException("Enter a connection name.")
        val contextWindow = if (draft.providerType == AiProviderType.ON_DEVICE) LOCAL_CONTEXT_TOKENS
            else draft.contextWindow.trim().takeIf(String::isNotEmpty)?.let {
            it.toIntOrNull()?.takeIf { tokens -> tokens > 0 }
                ?: throw AiProviderException("Enter a positive context window in tokens.")
        }
        dao.saveConnection(connection(draft, needsModel = true).copy(contextWindowTokens = contextWindow), draft.makeDefault)
    }

    suspend fun listModels(draft: AiConnectionDraft) = enabledOperation {
        val provider = client.provider(connection(draft, needsModel = false)) ?: throw AiProviderException(OFF)
        provider.listModels().filter(String::isNotBlank).distinct()
    }

    suspend fun testConnection(draft: AiConnectionDraft) = enabledOperation {
        val connection = connection(draft, needsModel = true)
        val provider = client.provider(connection) ?: throw AiProviderException(OFF)
        val start = System.nanoTime()
        var answered = false
        provider.chat(AiRequest(connection.model, listOf(AiMessage(AiRole.USER, "Reply with OK.")))).collect { event ->
            when (event) {
                is AiEvent.Text -> answered = answered || event.delta.isNotBlank()
                is AiEvent.Failed -> throw AiProviderException(event.message)
                else -> Unit
            }
        }
        if (!answered) throw AiProviderException("The model returned an empty reply.")
        val seconds = (System.nanoTime() - start) / 1e9
        String.format(Locale.getDefault(), "Connected · replied in %.1f s", seconds)
    }

    private suspend fun connection(draft: AiConnectionDraft, needsModel: Boolean): AiConnectionEntity {
        val current = draft.id?.let { dao.getConnection(it) ?: throw AiProviderException("This connection was deleted.") }
        val id = current?.id ?: UUID.randomUUID().toString()
        val default = current?.isDefault == true
        val createdAt = current?.createdAt ?: System.currentTimeMillis()
        if (draft.providerType == AiProviderType.ON_DEVICE) {
            return AiConnectionEntity(
                id, draft.name.trim(), AiProviderType.ON_DEVICE, "", UseCase.CHAT_ON_DEVICE.id,
                null, false, draft.canUseTools, default, createdAt, LOCAL_CONTEXT_TOKENS,
            )
        }
        val url = draft.baseUrl.trim().toHttpUrlOrNull()?.takeIf {
            it.encodedUsername.isEmpty() && it.encodedPassword.isEmpty() && it.query == null && it.fragment == null
        } ?: throw AiProviderException("Enter a valid HTTP or HTTPS server URL without credentials, a query, or a fragment.")
        if (needsModel && draft.model.isBlank()) throw AiProviderException("Choose or enter a model.")
        val plain = draft.newKey.trim()
        if (plain.any { it !in ' '..'~' }) throw AiProviderException("Enter an API key on one line.")
        val key = when {
            plain.isNotEmpty() -> useAiKey { keys.encrypt(plain, id) }
            draft.removeKey -> null
            else -> current?.encryptedKey
        }
        return AiConnectionEntity(
            id, draft.name.trim(), AiProviderType.OPENAI_COMPATIBLE, url.toString().trimEnd('/'),
            draft.model.trim(), key, draft.canSeeImages, draft.canUseTools, default, createdAt,
        )
    }

    private suspend fun <T : Any> enabledOperation(block: suspend () -> T): AiSettingsResult<T> = report {
        client.request { withContext(Dispatchers.IO) { block() } } ?: throw AiProviderException(OFF)
    }

    private suspend fun <T> report(block: suspend () -> T): AiSettingsResult<T> = try {
        AiSettingsResult.Success(block())
    } catch (e: AiKeyException) {
        AiSettingsResult.Error(e.message.orEmpty(), e.canReset)
    } catch (e: AiProviderException) {
        AiSettingsResult.Error(e.message.orEmpty())
    } catch (_: IllegalArgumentException) {
        AiSettingsResult.Error("Check the server URL and API key.")
    }

    private companion object {
        const val OFF = "The AI assistant is off or its data is being reset."
    }
}
