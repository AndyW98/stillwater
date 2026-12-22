package app.stillwater.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class LinkedFileAccessTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Lets everything be opened, and remembers what was. */
    class OpenProvider : ContentProvider() {
        override fun onCreate() = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            opened += uri.toString()
            val file = File.createTempFile("linked", ".bin").apply { writeText("x") }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?) = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

        companion object { val opened = mutableListOf<String>() }
    }

    private fun provider(authority: String) {
        Robolectric.buildContentProvider(OpenProvider::class.java).create(authority)
    }

    @Test fun `a readable file from another app is relinked`() {
        provider("com.example.documents")
        assertTrue(canRelink(context, "content://com.example.documents/tree/score.pdf"))
        assertFalse(canRelink(context, "content://com.example.gone/score.pdf"))
    }

    @Test fun `the app's own providers are never opened, however the reference is written`() {
        val own = "${context.packageName}.test-files"
        provider(own)
        OpenProvider.opened.clear()
        listOf(
            "content://$own/versions/note.md",
            "content://0@$own/versions/note.md",
            "content://${own.replace(".", "%2E")}/versions/note.md",
            "content://${context.packageName}/x",
        ).forEach { assertFalse(it, canRelink(context, it)) }
        assertEquals(emptyList<String>(), OpenProvider.opened)
    }
}
