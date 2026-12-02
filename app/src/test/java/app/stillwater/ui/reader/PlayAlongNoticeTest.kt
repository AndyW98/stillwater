package app.stillwater.ui.reader

import app.stillwater.score.AbcToMusicXml
import app.stillwater.score.LinkedScore
import app.stillwater.score.MapMeasure
import app.stillwater.score.MapPage
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.PlayAlong
import app.stillwater.score.ScoreMap
import app.stillwater.score.Tracking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the play bar says about how closely a score can be followed: honest about fallbacks. */
class PlayAlongNoticeTest {
    private val xml = AbcToMusicXml.convert("L:1/4\nK:C\n|C D E F|G A B c|d e f g|z4|").musicXml
    private val score = MusicXmlScore.parse(xml)
    private val shapes = ScoreMap.shapes(score)

    private fun linked(vararg levels: Tracking) = LinkedScore("x", xml, score, PlayAlong(
        ScoreMap(pages = listOf(MapPage(0, 100, 100, emptyList())), measures = levels.mapIndexed { i, l -> MapMeasure(0, 0, l, 0.0, 1.0, shape = shapes[i]) }),
        score,
    ))

    @Test fun `says how each part is followed and that uncertain notes fall back`() {
        assertNull(playAlongNotice(linked(Tracking.NOTE, Tracking.NOTE, Tracking.NOTE, Tracking.NOTE)))
        assertEquals("Followed by the bar throughout. Where a note is uncertain, its bar or line is marked instead.",
            playAlongNotice(linked(Tracking.MEASURE, Tracking.MEASURE, Tracking.MEASURE, Tracking.MEASURE)))
        val mixed = playAlongNotice(linked(Tracking.NOTE, Tracking.MEASURE, Tracking.LINE, Tracking.NONE))!!
        assertTrue(mixed, mixed.startsWith("Followed note by note in 1, by the bar in 1, by the line in 1 of 4 bars; 1 bars"))
        assertTrue(playAlongNotice(LinkedScore("x", xml, score, null))!!.contains("no map"))
    }

    @Test fun `an edit that changed the measure count says tracking isn't available`() {
        val shorter = MusicXmlScore.parse(AbcToMusicXml.convert("L:1/4\nK:C\n|C D E F|").musicXml)
        val l = linked(Tracking.NOTE, Tracking.NOTE, Tracking.NOTE, Tracking.NOTE)
        val notice = playAlongNotice(LinkedScore("x", xml, shorter, PlayAlong(l.playAlong!!.map, shorter)))!!
        assertTrue(notice, notice.contains("Convert the page again"))
    }
}
