package top.steeefanie.leafreader.storage

import org.junit.Assert.*
import org.junit.Test

class TypographyOptionsTest {
    @Test fun requestedStopsAndMiddleDefaults(){
        assertEquals(listOf(16,17,18,19,20,22,24,27,30,33,36),TypographyOptions.sizes.map{it.toInt()})
        assertEquals(22.0,ReadingSettings().fontSize,0.0)
        assertEquals(5,TypographyOptions.lines.size);assertEquals(5,TypographyOptions.margins.size)
        assertEquals(ReadingSettings().lineHeight,TypographyOptions.lines[2],0.0)
        assertEquals(ReadingSettings().margins,TypographyOptions.margins[2],0.0)
        assertEquals(5,TypographyOptions.paragraphs.size)
        assertEquals(ReadingSettings().paragraphSpacing,TypographyOptions.paragraphs[2],0.0)
        assertEquals(400,(ReadingSettings().fontWeight*400).toInt())
        assertEquals("system-default",ReadingSettings().font)
        assertEquals(listOf(0.0,.125,.25,.5,.75),TypographyOptions.paragraphs)
        assertEquals(1.6, TypographyOptions.nearest(TypographyOptions.lines, Double.NaN, 1.6), 0.0)
    }

    @Test fun savedSettingsRespectCurrentBounds() {
        val legacy = ReadingSettings(fontSize = 24.0, lineHeight = 1.8, paragraphSpacing = 1.25,
            margins = 1.5, fontWeight = 3.0, showStatusBar = false)
        assertEquals(legacy.copy(paragraphSpacing = .75, margins = 1.25, fontWeight = 2.5),
            TypographyOptions.normalize(legacy))
        val low = ReadingSettings(fontSize = 4.0, lineHeight = 0.0, paragraphSpacing = -.5,
            margins = -.4, fontWeight = 0.0)
        assertEquals(ReadingSettings(fontSize = 16.0, lineHeight = 1.2, paragraphSpacing = 0.0,
            margins = .25, fontWeight = .0025), TypographyOptions.normalize(low))
    }
}
