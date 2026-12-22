package app.stillwater.e2e

import android.content.Context
import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.stillwater.MainActivity
import app.stillwater.StillwaterApp
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File

/**
 * Shared set-up for the end-to-end journeys (docs/developer/e2e-tests.md).
 *
 * Each test starts from cleared app data (the orchestrator, see app/build.gradle.kts). Files reach the app the way a
 * user's do: a "Share to Stillwater" intent carrying content URIs ([launchWithShare]), never by writing into the
 * library behind the app's back.
 */
abstract class E2eBase {
    @get:Rule(order = 0) val screenshotOnFailure = object : TestWatcher() {
        override fun failed(e: Throwable?, description: Description) = captureScreenshot(description.methodName)
    }

    // The v2 rule keeps effects on the main thread. The older one resumed them on the thread that woke them, and ending
    // a concert then showed the system bars from Room's thread (CalledFromWrongThreadException).
    @get:Rule(order = 1) val rule = createEmptyComposeRule()

    /**
     * On failure, logs what was on screen (every Compose root's semantics tree) while the app is still open, then
     * closes the app. This wraps the test body and its @Before/@After, so it runs before the activity is finished.
     */
    @get:Rule(order = 2) val treeOnFailure = org.junit.rules.TestRule { base, description ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                try {
                    base.evaluate()
                } catch (t: Throwable) {
                    dumpTree(description.methodName)
                    throw t
                } finally {
                    runCatching { closeActivity() }
                    (ctx.applicationContext as android.app.Application).unregisterActivityLifecycleCallbacks(callbacks)
                }
            }
        }
    }

    /** Logs the semantics trees under the tag E2E-TREE (CI prints these lines when a journey fails). */
    protected fun dumpTree(label: String) {
        android.util.Log.e("E2E-TREE", "---- $label: resumed=${activity()?.javaClass?.simpleName}")
        // One line per node with text or a label (printToLog's collection default stops at the roots, and long log
        // messages are cut), then what the library holds.
        runCatching {
            val any = SemanticsMatcher("any node") { true }
            rule.onAllNodes(any).fetchSemanticsNodes().forEach { n ->
                val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("|") { it.text }
                val desc = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("|")
                val dialog = n.config.getOrNull(SemanticsProperties.IsDialog) != null
                if (text != null || desc != null || dialog) {
                    android.util.Log.e("E2E-TREE", "node ${n.id} ${n.boundsInRoot} text=$text desc=$desc dialog=$dialog")
                }
            }
        }.onFailure { android.util.Log.e("E2E-TREE", "could not read the tree", it) }
        runCatching {
            val ready = kotlinx.coroutines.runBlocking { container.localLibrary.allReady() }
            android.util.Log.e("E2E-TREE", "ready files: " + ready.joinToString { "${it.title} (${it.kind})" })
        }.onFailure { android.util.Log.e("E2E-TREE", "could not read the library", it) }
    }

    protected val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val instr = InstrumentationRegistry.getInstrumentation()

    protected val container get() = (ctx.applicationContext as StillwaterApp).container

    // Activities are started with Instrumentation.startActivitySync, not ActivityScenario: the scenario waits for
    // lifecycle callbacks of the test runner's monitor that never complete for this activity on the CI emulator.
    private fun start(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        instr.startActivitySync(intent)
        waitFor(60_000) { activity() != null }
    }

    @Volatile private var resumed: MainActivity? = null
    private val callbacks = object : android.app.Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(a: android.app.Activity) { if (a is MainActivity) resumed = a }
        override fun onActivityPaused(a: android.app.Activity) { if (a === resumed) resumed = null }
        override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
        override fun onActivityStarted(a: android.app.Activity) {}
        override fun onActivityStopped(a: android.app.Activity) {}
        override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
        override fun onActivityDestroyed(a: android.app.Activity) { if (a === resumed) resumed = null }
    }

    @org.junit.Before fun trackActivities() {
        (ctx.applicationContext as android.app.Application).registerActivityLifecycleCallbacks(callbacks)
    }

    /** The app's activity that is on screen now, if any (tracked with the platform's lifecycle callbacks). */
    protected fun activity(): MainActivity? = resumed

    protected fun onActivity(block: (MainActivity) -> Unit) {
        val a = checkNotNull(activity()) { "No resumed MainActivity" }
        instr.runOnMainSync { block(a) }
    }

    protected fun recreateActivity() {
        onActivity { it.recreate() }
        instr.waitForIdleSync()
        waitFor(60_000) { activity() != null }
    }

    protected fun closeActivity() {
        val a = activity() ?: return
        instr.runOnMainSync { a.finish() }
        waitFor(30_000) { activity() == null }
    }

    protected class Seed(val fileName: String, val mime: String, val bytes: ByteArray)

    protected fun pdf(name: String, pages: Int = 3) = Seed("$name.pdf", Fixtures.PDF_MIME, Fixtures.pdf(name, pages))
    protected fun musicXml(name: String) = Seed("$name.musicxml", Fixtures.MUSICXML_MIME, Fixtures.musicXml(name))

    /** Launches the app the way Android's share sheet does: Share → Stillwater with [seeds] attached. */
    protected fun launchWithShare(vararg seeds: Seed) {
        val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "library/e2e-fixtures").apply { mkdirs() }
        val uris = ArrayList<android.net.Uri>()
        for (s in seeds) {
            val f = File(dir, s.fileName).also { it.writeBytes(s.bytes) }
            uris += FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        }
        val share = Intent(ctx, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND_MULTIPLE
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        start(share)
        if (seeds.any { it.mime == Fixtures.PDF_MIME }) answerRolePrompt()
    }

    /**
     * Adding PDFs asks once what they are (#65): a dialog over the library that blocks every tap until answered.
     * Answer it the way a musician would, with "Sheet music", and wait for it to close.
     */
    protected fun answerRolePrompt() {
        val choice = hasText("Sheet music") and hasClickAction() and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.isDialog())
        waitFor(60_000) { rule.onAllNodes(choice).fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodes(choice).onFirst().performClick()
        waitFor(30_000) { rule.onAllNodes(androidx.compose.ui.test.isDialog()).fetchSemanticsNodes().isEmpty() }
    }

    protected fun launchPlain() {
        start(Intent(ctx, MainActivity::class.java))
    }

    // ------------------------------------------------------------------ waiting and finding

    /**
     * Waits for [condition]. While the app is between activities (for example coming back from the background) there is
     * briefly no Compose hierarchy to read: that counts as "not yet", not as a failure.
     */
    protected fun waitFor(timeoutMs: Long = 30_000, condition: () -> Boolean) = rule.waitUntil(timeoutMs) {
        try { condition() } catch (e: IllegalStateException) {
            if (e.message?.startsWith("No compose hierarchies found") == true) false else throw e
        }
    }

    protected fun shows(text: String, substring: Boolean = false): Boolean =
        rule.onAllNodesWithText(text, substring = substring, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    protected fun showsDesc(text: String, substring: Boolean = false): Boolean =
        rule.onAllNodesWithContentDescription(text, substring = substring, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    protected fun showsClickLabel(label: String): Boolean = rule.onAllNodes(clickLabel(label)).fetchSemanticsNodes().isNotEmpty()

    protected fun clickLabel(label: String) = SemanticsMatcher("has click label '$label'") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == label
    }

    /** Clicks the first node matching [matcher] that is actually on screen (a closed drawer or sheet may hold duplicates). */
    protected fun clickFirstDisplayed(matcher: SemanticsMatcher) {
        val count = rule.onAllNodes(matcher).fetchSemanticsNodes().size
        for (i in 0 until count) {
            val node = rule.onAllNodes(matcher)[i]
            if (runCatching { node.assertIsDisplayed() }.isSuccess) {
                node.performClick()
                return
            }
        }
        throw AssertionError("No displayed node for: ${matcher.description}")
    }

    protected fun clickText(text: String) = clickFirstDisplayed(hasText(text) and hasClickAction())

    protected fun clickBack() {
        waitFor { showsDesc("Back") }
        clickFirstDisplayed(androidx.compose.ui.test.hasContentDescription("Back") and hasClickAction())
    }

    // ------------------------------------------------------------------ library

    /**
     * Waits until every title has finished importing (the library's own record), then until the library grid shows the
     * first of them. The grid is lazy and its cards are large, so on a phone only the first one or two exist in the UI
     * at a time: the others are reached by scrolling ([scrollLibraryTo]), as a user would.
     */
    protected fun waitForLibrary(vararg titles: String) {
        waitFor(120_000) {
            val ready = kotlinx.coroutines.runBlocking { container.localLibrary.allReady() }
            titles.all { t -> ready.any { it.title.contains(t, ignoreCase = true) } }
        }
        titles.firstOrNull()?.let(::scrollLibraryTo)
    }

    /** Scrolls the library grid (the tallest scrollable on screen) until the card titled [title] is visible. */
    protected fun scrollLibraryTo(title: String) {
        val target = hasText(title, substring = true, ignoreCase = true)
        waitFor(60_000) {
            val grids = rule.onAllNodes(androidx.compose.ui.test.hasScrollAction()).fetchSemanticsNodes()
            val tallest = grids.indices.maxByOrNull { grids[it].boundsInRoot.height }
            if (tallest != null) {
                runCatching {
                    rule.onAllNodes(androidx.compose.ui.test.hasScrollAction())[tallest]
                        .performScrollToNode(target)
                }
            }
            rule.onAllNodes(target).fetchSemanticsNodes().isNotEmpty()
        }
    }

    protected fun openFromLibrary(title: String) {
        waitForLibrary(title)
        scrollLibraryTo(title)
        rule.onAllNodesWithText(title, substring = true, ignoreCase = true).onFirst().performClick()
    }

    /** Selects [titles] in the library and adds them to a new concert [concert] (they land in Unordered). */
    protected fun createConcertFromLibrary(concert: String, vararg titles: String) {
        waitForLibrary(*titles)
        scrollLibraryTo(titles[0])
        rule.onAllNodesWithText(titles[0], substring = true, ignoreCase = true).onFirst().performTouchInput { longClick() }
        // Selecting adds the selection bar above the grid, which can push the next cards out of view.
        waitFor { shows("Add to concert") }
        for (t in titles.drop(1)) {
            scrollLibraryTo(t)
            rule.onAllNodesWithText(t, substring = true, ignoreCase = true).onFirst().performClick()
        }
        waitFor { shows("Add to concert") }
        rule.onNodeWithText("Add to concert").performClick()
        val nameField = hasSetTextAction() and hasText("New concert")
        waitFor { rule.onAllNodes(nameField).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(nameField).performTextInput(concert)
        clickText("Add")
        waitFor { shows(concert) }
        rule.onNodeWithText("Done").performClick()
    }

    protected fun openConcert(concert: String) {
        // Already on the Concerts list (for example after Back from the editor), or go there from the navigation.
        waitFor { shows(concert) || rule.onAllNodes(hasText("Concerts") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        if (!shows(concert)) clickText("Concerts")
        waitFor { shows(concert) }
        rule.onAllNodesWithText(concert, ignoreCase = true).onFirst().performClick()
        waitFor { shows("Performance order") }
    }

    // ------------------------------------------------------------------ concert programme

    protected fun yOf(title: String): Float {
        waitFor { shows(title, substring = true) }
        return rule.onAllNodesWithText(title, substring = true, ignoreCase = true).onFirst().fetchSemanticsNode().positionInRoot.y
    }

    /** The number of rows with a "1." style label, which only pieces in the performance order have. */
    protected fun orderedCount(): Int = rule.onAllNodes(
        SemanticsMatcher("numbered row") {
            it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text?.matches(Regex("\\d+\\.")) == true
        },
    ).fetchSemanticsNodes().size

    /** [titles] are on screen top to bottom in this order, and the first [ordered] of them are numbered. */
    protected fun assertProgramme(ordered: Int, vararg titles: String) {
        val ys = titles.map { yOf(it) }
        check(ys.zipWithNext().all { (a, b) -> a < b }) { "Expected order ${titles.toList()} but rows are at $ys" }
        check(orderedCount() == ordered) { "Expected $ordered pieces in the performance order, saw ${orderedCount()}" }
    }

    /** The piece's own menu button (the one level with its title). */
    protected fun pieceMenu(title: String) {
        val y = yOf(title)
        val nodes = rule.onAllNodesWithContentDescription("Piece options").fetchSemanticsNodes()
        val best = nodes.indices.minByOrNull { Math.abs(nodes[it].boundsInRoot.center.y - (y + 20f)) } ?: error("No piece menus")
        rule.onAllNodesWithContentDescription("Piece options")[best].performClick()
    }

    /** Long-press the piece's handle and drag it [dy] pixels (negative: up), like a finger would. */
    protected fun dragPiece(title: String, dy: Float) {
        rule.onNodeWithContentDescription("Reorder $title", substring = true).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 200)
            val steps = 30
            repeat(steps) { moveBy(Offset(0f, dy / steps), delayMillis = 32) }
            advanceEventTime(200)
            up()
        }
        rule.waitForIdle()
    }

    // ------------------------------------------------------------------ reader

    protected fun waitForPage(label: String) = waitFor(60_000) { shows(label) }

    /** Scrolls the open PDF until the reader reports [label] (for example "Page 2 of 3"). */
    protected fun scrollToPage(label: String, maxSwipes: Int = 10) {
        repeat(maxSwipes) {
            if (shows(label)) return
            rule.onAllNodes(androidx.compose.ui.test.isRoot()).onFirst().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.55f) }
            rule.waitForIdle()
        }
        waitForPage(label)
    }

    // ------------------------------------------------------------------ failure evidence

    private fun captureScreenshot(testName: String) {
        runCatching {
            val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
            fun shell(cmd: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(cmd)).use { it.readBytes() }
            shell("mkdir -p /sdcard/e2e-failures")
            shell("screencap -p /sdcard/e2e-failures/$testName.png")
        }
    }
}
