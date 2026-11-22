package com.imluckii.watchparty.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpRangeTest {

    @Test
    fun noHeaderMeansTheWholeFile() {
        assertEquals(RangeRequest.Full(100), HttpRange.parse(null, 100))
        assertEquals(RangeRequest.Full(100), HttpRange.parse("   ", 100))
    }

    @Test
    fun parsesNormalOpenEndedAndSuffixRanges() {
        assertEquals(
            RangeRequest.Partial(ByteRange(10, 19), 100),
            HttpRange.parse("bytes=10-19", 100),
        )
        assertEquals(
            RangeRequest.Partial(ByteRange(90, 99), 100),
            HttpRange.parse("bytes=90-", 100),
        )
        assertEquals(
            RangeRequest.Partial(ByteRange(95, 99), 100),
            HttpRange.parse("bytes=-5", 100),
        )
        assertEquals(
            RangeRequest.Partial(ByteRange(0, 99), 100),
            HttpRange.parse("bytes=-500", 100),
        )
    }

    @Test
    fun clampsEndAndRejectsUnsatisfiableStarts() {
        assertEquals(
            RangeRequest.Partial(ByteRange(50, 99), 100),
            HttpRange.parse("bytes=50-500", 100),
        )
        assertEquals(RangeRequest.Unsatisfiable(100), HttpRange.parse("bytes=100-", 100))
        assertEquals(RangeRequest.Unsatisfiable(0), HttpRange.parse("bytes=0-1", 0))
    }

    @Test
    fun rejectsMalformedAndMultiRangeRequests() {
        assertEquals(RangeRequest.Malformed, HttpRange.parse("items=0-1", 100))
        assertEquals(RangeRequest.Malformed, HttpRange.parse("bytes=5-2", 100))
        assertEquals(RangeRequest.Malformed, HttpRange.parse("bytes=0-1,4-5", 100))
        assertEquals(RangeRequest.Malformed, HttpRange.parse("bytes=abc-def", 100))
        assertEquals(RangeRequest.Malformed, HttpRange.parse("bytes=-", 100))
    }

    @Test
    fun formatsContentRanges() {
        assertEquals("bytes 0-9/100", HttpRange.contentRange(ByteRange(0, 9), 100))
        assertTrue(HttpRange.unsatisfiedContentRange(100).contains("*/100"))
    }
}
