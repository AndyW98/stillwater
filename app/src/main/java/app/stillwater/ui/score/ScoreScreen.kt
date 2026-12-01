package app.stillwater.ui.score

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.stillwater.source.OpenTarget
import app.stillwater.source.SourceId
import app.stillwater.ui.appContainer
import app.stillwater.ui.openExternally
import app.stillwater.ui.theme.Sw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Shows a MusicXML file inside Stillwater (#48), the secondary way to open one: used when no notation app is
 * installed. Renders offline with the bundled OpenSheetMusicDisplay (assets/osmd, BSD-3-Clause) in a WebView that
 * can't load anything from the network. "Open with another app" goes through the same [openExternally] as everywhere
 * else. Real rendering needs a device (Robolectric can't run WebView pages).
 */
@Composable
fun ScoreScreen(fileId: String, onBack: () -> Unit, onMessage: (String) -> Unit, handleSystemBack: Boolean = true) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var xml by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>("Loading…") }
    BackHandler(enabled = handleSystemBack, onBack = onBack)
    LaunchedEffect(fileId) {
        val loaded = withContext(Dispatchers.IO) {
            val file = container.localLibrary.get(fileId) ?: return@withContext null
            title = file.title
            val (path, uri) = container.localLibrary.mediaFileOrUri(file)
            runCatching {
                path?.readText() ?: uri?.let { u ->
                    context.contentResolver.openInputStream(android.net.Uri.parse(u))?.use { it.readBytes().decodeToString() }
                }
            }.getOrNull()
        }
        if (loaded == null) status = "This score can't be read." else xml = loaded
    }

    Column(Modifier.fillMaxSize().background(Sw.Content)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            IconButton(onClick = {
                scope.launch {
                    val target = container.sources.source(SourceId.ThisDevice)?.open(fileId) as? OpenTarget.External
                    if (target == null || !openExternally(context, target, anyApp = true)) onMessage("No app on this device can open this file")
                }
            }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open with another app") }
        }
        Box(Modifier.fillMaxSize().background(Color.White)) {
            xml?.let { music -> ScoreWebView(music) { error -> status = error } }
            status?.let { Text(it, Modifier.align(Alignment.Center), color = Color.DarkGray) }
        }
    }
}

/** The OSMD page; [onStatus] gets null once the score is drawn, or an error message. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ScoreWebView(xml: String, onStatus: (String?) -> Unit) {
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.blockNetworkLoads = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            addJavascriptInterface(ScoreBridge { error ->
                post { onStatus(error.takeIf { it.isNotBlank() }?.let { "This MusicXML couldn't be shown: $it" }) }
            }, "Stillwater")
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript("show(${JSONObject.quote(xml)})", null)
                }
            }
            loadDataWithBaseURL(BASE_URL, scorePage(), "text/html", "utf-8", null)
        }
    })
}

/** Called from the page when OSMD has drawn the score (empty) or failed (the error). */
private class ScoreBridge(private val onDone: (String) -> Unit) {
    @JavascriptInterface fun done(error: String) = onDone(error)
}

private const val BASE_URL = "file:///android_asset/osmd/"

/** The viewer page: OSMD draws the score as SVG and reports back through the `Stillwater` bridge. */
internal fun scorePage(): String = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<style>body{margin:0;background:#fff}#score{padding:8px}</style>
<script src="opensheetmusicdisplay.min.js"></script></head>
<body><div id="score"></div><script>
function show(xml) {
  try {
    var osmd = new opensheetmusicdisplay.OpenSheetMusicDisplay("score", {autoResize: true, backend: "svg", drawTitle: true});
    osmd.load(xml).then(function () { osmd.render(); Stillwater.done(""); }, function (e) { Stillwater.done(String(e)); });
  } catch (e) { Stillwater.done(String(e)); }
}
</script></body></html>"""
