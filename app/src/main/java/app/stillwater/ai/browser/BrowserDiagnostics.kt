package app.stillwater.ai.browser

/** What the assistant's WebView reports about itself, shown as "Browser details" in debug mode. */
data class BrowserDiagnostics(
    val webViewPackage: String?,
    val multiProfile: Boolean,
    val profile: String,
    val widthPx: Int,
    val heightPx: Int,
    val attached: Boolean,
    val shown: Boolean,
    val hardwareAccelerated: Boolean,
    val url: String?,
    val progress: Int,
    val committedUrl: String?,
    val pageReady: Boolean,
    val ownerInControl: Boolean,
    val lastError: String?,
) {
    fun format(): String = listOf(
        "WebView: ${webViewPackage ?: "unknown"}",
        "Separate storage (multi-profile): ${multiProfile.yesNo()}",
        "Profile: $profile",
        "View size: $widthPx × $heightPx px",
        "Attached: ${attached.yesNo()} · Shown: ${shown.yesNo()} · Hardware accelerated: ${hardwareAccelerated.yesNo()}",
        "Address: ${url ?: "none"}",
        "Load progress: $progress%",
        "Committed page: ${committedUrl ?: "none"}",
        "Page read by assistant: ${pageReady.yesNo()}",
        "In control: ${if (ownerInControl) "you" else "assistant"}",
        "Last error: ${lastError ?: "none"}",
    ).joinToString("\n")

    private fun Boolean.yesNo() = if (this) "yes" else "no"
}
