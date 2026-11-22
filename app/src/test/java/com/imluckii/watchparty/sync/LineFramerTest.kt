package com.imluckii.watchparty.sync

import org.junit.Assert.assertEquals
import org.junit.Test

internal class LineFramerTest {

    @Test
    fun splitsFramesAcrossChunks() {
        val lines = mutableListOf<String>()
        val framer = LineFramer(onFrame = { lines += it })
        framer.feed("{\"t\":\"pi")
        framer.feed("ng\"}\n{\"t\":\"po")
        framer.feed("ng\"}\n")
        assertEquals(listOf("""{"t":"ping"}""", """{"t":"pong"}"""), lines)
    }

    @Test
    fun handlesSeveralFramesInOneChunkAndBlankLines() {
        val lines = mutableListOf<String>()
        val framer = LineFramer(onFrame = { lines += it })
        framer.feed("\n{\"a\":1}\n\n{\"b\":2}\n")
        assertEquals(listOf("""{"a":1}""", """{"b":2}"""), lines)
    }

    @Test
    fun trimsWindowsNewlines() {
        val lines = mutableListOf<String>()
        val framer = LineFramer(onFrame = { lines += it })
        framer.feed("{\"a\":1}\r\n")
        assertEquals(listOf("""{"a":1}"""), lines)
    }

    @Test
    fun bufferIsBoundedAndKeepsTheTail() {
        val lines = mutableListOf<String>()
        val framer = LineFramer(maxBuffer = 16, onFrame = { lines += it })
        framer.feed("x".repeat(64))
        framer.feed("\n")
        // The bound is applied before splitting, exactly like `lineReader` in transport.ts.
        assertEquals(1, lines.size)
        assertEquals(15, lines[0].length)

        framer.feed("{\"tail\":1}\n")
        assertEquals("""{"tail":1}""", lines[1])
    }

    @Test
    fun resetDropsAPartialFrame() {
        val lines = mutableListOf<String>()
        val framer = LineFramer(onFrame = { lines += it })
        framer.feed("{\"half\":")
        framer.reset()
        framer.feed("{\"full\":1}\n")
        assertEquals(listOf("""{"full":1}"""), lines)
    }
}
