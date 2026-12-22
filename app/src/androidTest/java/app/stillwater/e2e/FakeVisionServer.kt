package app.stillwater.e2e

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.Collections
import kotlin.concurrent.thread

/**
 * A stand-in for the person's AI provider, on this device's loopback address only: answers every chat request with
 * the same two bars of music, streamed like a real provider, unless told to refuse ([refuseNext]).
 */
class FakeVisionServer : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val baseUrl = "http://127.0.0.1:${socket.localPort}/v1"

    /** While false, requests wait, so a test can look at a conversion that is still running. */
    @Volatile var answering = true
    /** How many of the next requests are refused. */
    @Volatile var refuseNext = 0
    /** Requests received so far. */
    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = try { socket.accept() } catch (_: SocketException) { break }
                thread(isDaemon = true) { runCatching { client.use(::answer) } }
            }
        }
    }

    private fun answer(client: Socket) {
        val input = client.getInputStream().buffered()
        fun line(): String = buildString {
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) append(c.toChar())
            }
        }
        val request = line()
        var length = 0
        while (true) {
            val header = line().ifEmpty { break }
            if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(':').trim().toInt()
        }
        repeat(length) { input.read() }
        val refused = synchronized(this) {
            requests += request
            (refuseNext > 0).also { if (it) refuseNext-- }
        }
        while (!answering) Thread.sleep(50)
        val (status, type, body) = if (refused) {
            Triple("400 Bad Request", "application/json", """{"error":{"message":"refused by the test"}}""")
        } else {
            val abc = "L:1/4\\nM:4/4\\nK:C\\nC D E F | G A B c |]"
            Triple("200 OK", "text/event-stream",
                "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"$abc\"}}]}\n\ndata: [DONE]\n\n")
        }
        val bytes = body.toByteArray()
        client.getOutputStream().apply {
            write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }

    override fun close() {
        answering = true
        socket.close()
    }
}
