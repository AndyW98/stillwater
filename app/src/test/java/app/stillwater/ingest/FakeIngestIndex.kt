package app.stillwater.ingest

import app.stillwater.core.model.IngestStatus

class FakeIngestIndex : IngestIndex {
    val pending = mutableMapOf<String, PendingVideo>()
    val status = mutableMapOf<String, IngestStatus>()
    val progress = mutableMapOf<String, MutableList<Float?>>()
    val ready = mutableMapOf<String, IngestResult>()
    val failed = mutableMapOf<String, String>()

    override suspend fun insertPending(video: PendingVideo) {
        pending[video.id] = video
        status[video.id] = IngestStatus.PENDING
    }
    override suspend fun loadPending(id: String) = pending[id]
    override suspend fun setStatus(id: String, status: IngestStatus, progress: Float?) {
        this.status[id] = status
        this.progress.getOrPut(id) { mutableListOf() }.add(progress)
    }
    override suspend fun markReady(id: String, result: IngestResult) {
        status[id] = IngestStatus.READY
        ready[id] = result
    }
    override suspend fun status(id: String): IngestStatus? = status[id]

    override suspend fun markFailed(id: String, message: String) {
        status[id] = IngestStatus.FAILED
        failed[id] = message
    }
}
