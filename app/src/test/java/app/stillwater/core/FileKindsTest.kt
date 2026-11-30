package app.stillwater.core

import app.stillwater.core.model.FileKind
import app.stillwater.core.model.FileKinds
import org.junit.Assert.assertEquals
import org.junit.Test

class FileKindsTest {
    @Test fun pdfByMimeAndByExtension() {
        assertEquals(FileKind.PDF, FileKinds.detect("application/pdf", null))
        assertEquals(FileKind.PDF, FileKinds.detect(null, "Score.PDF"))
    }

    @Test fun videoAndAudioByMimeAndByExtension() {
        assertEquals(FileKind.VIDEO, FileKinds.detect("video/mp4", null))
        assertEquals(FileKind.VIDEO, FileKinds.detect("audio/mp4", null))
        assertEquals(FileKind.VIDEO, FileKinds.detect(null, "clip.mkv"))
        // MP4 files are sometimes served as application/mp4.
        assertEquals(FileKind.VIDEO, FileKinds.detect("application/mp4", null))
    }

    @Test fun genericMimeFallsBackToExtension() {
        assertEquals(FileKind.PDF, FileKinds.detect("application/octet-stream", "notes.pdf"))
        assertEquals(FileKind.VIDEO, FileKinds.detect("binary/octet-stream", "a.mp4"))
        assertEquals(true, FileKinds.isGeneric("application/octet-stream; charset=binary"))
        assertEquals(true, FileKinds.isGeneric(" "))
        assertEquals(false, FileKinds.isGeneric("video/mp4"))
    }

    @Test fun everythingElseIsOther() {
        assertEquals(FileKind.OTHER, FileKinds.detect("text/plain", "a.txt"))
        assertEquals(FileKind.OTHER, FileKinds.detect(null, null))
    }

    @Test fun mimeNamingVideoOrPdfWinsOverExtension() {
        assertEquals(FileKind.PDF, FileKinds.detect("application/pdf", "clip.mp4"))
        assertEquals(FileKind.VIDEO, FileKinds.detect("video/mp4", "notes.pdf"))
        assertEquals(FileKind.VIDEO, FileKinds.detect("video/mp4", "notes.txt"))
    }

    @Test fun extensionNamingVideoOrPdfWinsOverAnOtherMime() {
        // Matroska isn't always reported as video/…; a mislabelled download keeps its real kind.
        assertEquals(FileKind.VIDEO, FileKinds.detect("application/x-matroska", "film.mkv"))
        assertEquals(FileKind.VIDEO, FileKinds.detect("text/plain", "a.mp4"))
        assertEquals(FileKind.PDF, FileKinds.detect("text/html", "manual.pdf"))
        assertEquals(FileKind.OTHER, FileKinds.detect("text/plain", "a.txt"))
        assertEquals(FileKind.OTHER, FileKinds.detect("application/x-subrip", "c.srt"))
    }

    @Test fun markdownByMimeOrExtension() {
        assertEquals(FileKind.MARKDOWN, FileKinds.detect("text/markdown", "notes"))
        assertEquals(FileKind.MARKDOWN, FileKinds.detect("text/x-markdown; charset=utf-8", null))
        assertEquals(FileKind.MARKDOWN, FileKinds.detect(null, "README.md"))
        assertEquals(FileKind.MARKDOWN, FileKinds.detect("text/plain", "Notes.Markdown"))
        assertEquals(FileKind.MARKDOWN, FileKinds.detect("application/octet-stream", "a.md"))
        assertEquals(FileKind.PDF, FileKinds.detect("application/pdf", "a.md"))
    }
}
