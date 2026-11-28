package app.stillwater.ai.actions

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import kotlin.coroutines.resume

/** Sends only the approved query to DuckDuckGo's keyless HTML search endpoint. */
internal class WebSearchAction(
    baseHttp: OkHttpClient,
    private val endpoint: HttpUrl = "https://html.duckduckgo.com/html/".toHttpUrl(),
) : AiAction {
    private val http = baseHttp.newBuilder().followRedirects(false).followSslRedirects(false).build()
    override val id = "web_search"
    override val description = "Search the public web. Sends the query to DuckDuckGo and returns source URLs and excerpts."
    override val readOnly = false
    override val parametersJsonSchema = """
        {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}
    """.trimIndent()

    @Serializable private data class Query(val query: String)

    override suspend fun run(argumentsJson: String): String {
        val query = Json.decodeFromString<Query>(argumentsJson).query.trim()
        require(query.isNotEmpty() && query.length <= 512)
        val url = endpoint.newBuilder().addQueryParameter("q", query).build()
        val request = Request.Builder().url(url).header("Accept", "text/html").build()
        return suspendCancellableCoroutine { result ->
            val call = http.newCall(request)
            result.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    result.resume("Couldn't reach DuckDuckGo.")
                }

                override fun onResponse(call: Call, response: Response) {
                    val answer = try {
                        response.use {
                            when (it.code) {
                                202, 403, 429 -> "DuckDuckGo did not accept the search. Try again later."
                                200 -> {
                                    val body = it.body.source()
                                    if (body.request(524_289L)) "The search response was too large."
                                    else parseSearchResults(body.readUtf8(), url)
                                }
                                else -> "DuckDuckGo returned an error (${it.code})."
                            }
                        }
                    } catch (_: IOException) {
                        "Couldn't read DuckDuckGo's response."
                    }
                    result.resume(answer)
                }
            })
        }
    }
}

internal fun parseSearchResults(html: String, base: HttpUrl): String {
    val doc = Jsoup.parse(html, base.toString())
    if (doc.selectFirst("#challenge-form, #anomaly-modal") != null) return "DuckDuckGo did not accept the search. Try again later."
    return doc.select(".result:not(.result--ad)").asSequence().mapNotNull { item ->
        val link = item.selectFirst(".result__a") ?: return@mapNotNull null
        val url = link.absUrl("href").toHttpUrlOrNull() ?: return@mapNotNull null
        val target = if (url.host == "duckduckgo.com" && url.encodedPath == "/l/") {
            url.queryParameter("uddg")?.toHttpUrlOrNull() ?: return@mapNotNull null
        } else url
        val title = link.text().take(200)
        val excerpt = item.selectFirst(".result__snippet")?.text().orEmpty().take(400)
        listOf(title, target.toString(), excerpt).filter(String::isNotBlank).joinToString("\n")
    }.distinct().take(6).joinToString("\n\n").ifEmpty { "No web results." }
}
