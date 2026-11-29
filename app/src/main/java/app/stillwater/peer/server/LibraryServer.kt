package app.stillwater.peer.server

import app.stillwater.core.model.FileKinds
import app.stillwater.peer.protocol.PeerInfoDto
import app.stillwater.peer.protocol.PeerProtocol
import io.ktor.http.ContentDisposition
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Routes for the read-only LAN library endpoint. Pure JVM so it is testable without a device. */
fun Application.stillwaterPeerApi(library: ServedLibrary, identity: () -> PeerInfoDto) {
    val json = PeerProtocol.json
    routing {
        get(PeerProtocol.PATH_INFO) {
            call.respondText(json.encodeToString(PeerInfoDto.serializer(), identity()), ContentType.Application.Json)
        }
        get(PeerProtocol.PATH_LIBRARY) {
            call.respondText(json.encodeToString(app.stillwater.peer.protocol.LibraryDto.serializer(), library.snapshot()), ContentType.Application.Json)
        }
        get("/api/v1/videos/{id}/thumbnail") {
            val f = call.parameters["id"]?.let { library.thumbnail(it) }
            if (f == null || !f.exists()) call.respond(HttpStatusCode.NotFound) else call.respondFile(f)
        }
        get("/api/v1/videos/{id}/subtitles/{lang}") {
            val f = call.parameters["id"]?.let { id -> call.parameters["lang"]?.let { library.subtitle(id, it) } }
            if (f == null || !f.exists()) call.respond(HttpStatusCode.NotFound)
            else call.respondText(f.readText(), ContentType.parse("application/x-subrip"))
        }
        get("/api/v1/videos/{id}/stream") {
            val media = call.parameters["id"]?.let { library.openMedia(it) }
            // Only videos are served here, so a generic type (some providers report octet-stream) says video.
            if (media == null) call.respond(HttpStatusCode.NotFound) else streamRange(call, media, ContentType.Video.Any)
        }
        get("/api/v1/files/{id}/thumbnail") {
            val f = call.parameters["id"]?.let { library.fileThumbnail(it) }
            if (f == null || !f.exists()) call.respond(HttpStatusCode.NotFound) else call.respondFile(f)
        }
        get(PeerProtocol.versionInkPath("{id}", "{versionId}")) {
            val id = call.parameters["id"]
            val version = call.parameters["versionId"]
            val ink = if (id != null && version != null) library.versionInk(id, version) else null
            if (ink == null || !ink.isFile) call.respond(HttpStatusCode.NotFound) else call.respondFile(ink)
        }
        get("/api/v1/files/{id}/stream") {
            val media = call.parameters["id"]?.let { library.openFile(it) }
            if (media == null) {
                call.respond(HttpStatusCode.NotFound)
            } else {
                media.fileName?.let {
                    call.response.header(
                        HttpHeaders.ContentDisposition,
                        ContentDisposition.Inline.withParameter(ContentDisposition.Parameters.FileName, it, encodeValue = true).toString(),
                    )
                }
                streamRange(call, media, ContentType.Application.OctetStream)
            }
        }
    }
}

/** Streams [media] honouring a Range header; [fallback] is the type sent when its own says nothing. */
private suspend fun streamRange(call: ApplicationCall, media: MediaHandle, fallback: ContentType) {
    val length = media.length
    val type = media.mimeType?.takeUnless { FileKinds.isGeneric(it) }
        ?.let { runCatching { ContentType.parse(it) }.getOrNull() } ?: fallback
    call.response.header(HttpHeaders.AcceptRanges, "bytes")
    when (val range = ByteRange.parse(call.request.headers[HttpHeaders.Range], length)) {
        ByteRange.Full -> call.respondOutputStream(type, HttpStatusCode.OK, length) { copy(media, 0, length) }
        is ByteRange.Partial -> {
            call.response.header(HttpHeaders.ContentRange, "bytes ${range.start}-${range.endInclusive}/$length")
            call.respondOutputStream(type, HttpStatusCode.PartialContent, range.length) { copy(media, range.start, range.length) }
        }
        ByteRange.Unsatisfiable -> {
            call.response.header(HttpHeaders.ContentRange, "bytes */$length")
            call.respond(HttpStatusCode.RequestedRangeNotSatisfiable)
        }
    }
}

private suspend fun java.io.OutputStream.copy(media: MediaHandle, offset: Long, count: Long) = withContext(Dispatchers.IO) {
    media.openAt(offset).use { input ->
        val buf = ByteArray(64 * 1024)
        var left = count
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) break
            write(buf, 0, n)
            left -= n
        }
    }
}

/** Embedded CIO server on an ephemeral port; the port is advertised via NSD. */
class LibraryServer(
    private val library: ServedLibrary,
    private val identity: () -> PeerInfoDto,
) {
    private var server: EmbeddedServer<*, *>? = null

    /** Starts (idempotently) and returns the bound port. */
    suspend fun start(): Int {
        server?.let { return it.engine.resolvedConnectors().first().port }
        val s = embeddedServer(CIO, port = 0, host = "0.0.0.0") { stillwaterPeerApi(library, identity) }
        s.startSuspend(wait = false)
        server = s
        return s.engine.resolvedConnectors().first().port
    }

    suspend fun stop() {
        server?.stopSuspend(gracePeriodMillis = 500, timeoutMillis = 2_000)
        server = null
    }
}
