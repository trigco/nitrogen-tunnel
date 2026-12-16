package com.trigco.nitrogen

import com.trigco.nitrogen.ui.noteHtmlWithBanglaFont
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteHtmlTest {
    @Test
    fun viewportInjectedIntoHead() {
        val out = noteHtmlWithBanglaFont(
            "<html><head><title>x</title></head><body>hi</body></html>",
        )
        assertTrue(out.contains("name=\"viewport\""))
        assertTrue(out.indexOf("viewport") < out.indexOf("</head>"))
        assertTrue(out.contains("Baloo Da 2"))
        assertTrue(out.contains("max-width:100%"))
    }

    @Test
    fun viewportInjectedForFragment() {
        val out = noteHtmlWithBanglaFont("<div>বাংলা note</div>")
        assertTrue(out.startsWith("<meta name=\"viewport\""))
        assertTrue(out.contains("unicode-range:U+0980-09FF"))
    }

    @Test
    fun authorViewportPreserved() {
        val note = "<meta name='viewport' content='width=600'>" +
            "<body>x</body>"
        val out = noteHtmlWithBanglaFont(note)
        assertEquals(1, out.split("viewport").size - 1)
        assertTrue(out.contains("width=600"))
    }
}
