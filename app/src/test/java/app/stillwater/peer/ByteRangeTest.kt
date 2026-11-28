package app.stillwater.peer

import app.stillwater.peer.server.ByteRange
import org.junit.Assert.assertEquals
import org.junit.Test

class ByteRangeTest {
    @Test fun forms() {
        assertEquals(ByteRange.Full, ByteRange.parse(null, 100))
        assertEquals(ByteRange.Partial(0, 99), ByteRange.parse("bytes=0-", 100))
        assertEquals(ByteRange.Partial(10, 19), ByteRange.parse("bytes=10-19", 100))
        assertEquals(ByteRange.Partial(90, 99), ByteRange.parse("bytes=90-500", 100))
        assertEquals(ByteRange.Partial(80, 99), ByteRange.parse("bytes=-20", 100))
        assertEquals(ByteRange.Partial(0, 99), ByteRange.parse("bytes=-500", 100))
        assertEquals(ByteRange.Unsatisfiable, ByteRange.parse("bytes=100-", 100))
        assertEquals(ByteRange.Full, ByteRange.parse("bytes=0-1,5-6", 100))
        assertEquals(ByteRange.Full, ByteRange.parse("items=0-1", 100))
        assertEquals(ByteRange.Full, ByteRange.parse("bytes=x-y", 100))
    }
}
