package app.stillwater.ui.note

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NoteSettingsTest {
    @Test fun `web pictures are off by default and the choice persists`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertFalse(NoteSettings(context).webPictures.value)
        NoteSettings(context).setWebPictures(true)
        assertTrue(NoteSettings(context).webPictures.value)
    }

    @Test fun `finds the hosts of web pictures only`() {
        val note = """
            # Trip
            ![Map](https://maps.example.com/a.png "title") and ![again](https://MAPS.example.com/b.png)
            ![local](photos/beach.jpg) [a link](https://not-a-picture.org/)
            <img alt="x" src="http://user@img.example.org:8080/x.gif">
        """.trimIndent()
        assertEquals(listOf("maps.example.com", "img.example.org"), webPictureHosts(note))
        assertEquals(emptyList<String>(), webPictureHosts("no pictures here"))
    }
}
