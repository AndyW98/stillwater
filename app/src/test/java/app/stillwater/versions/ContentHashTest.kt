package app.stillwater.versions

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ContentHashTest {
    @Test fun `sha256 of abc`() = runTest {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ContentHash.sha256("abc".byteInputStream()),
        )
    }

    @Test fun `sha256 of empty and of a multi-buffer stream`() = runTest {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", ContentHash.sha256(ByteArray(0).inputStream()))
        val big = ByteArray(100_000) { (it % 251).toByte() }
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(big).joinToString("") { "%02x".format(it) }
        assertEquals(expected, ContentHash.sha256(big.inputStream()))
    }
}
