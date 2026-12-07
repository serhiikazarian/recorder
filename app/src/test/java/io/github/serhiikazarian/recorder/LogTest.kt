package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Test

class LogTest {
    @Test
    fun aShortLogOnlyGrows() {
        assertEquals("one\ntwo\n", newestLog("one\n", "two\n", max = 8))
    }

    @Test
    fun pastItsSizeTheOlderHalfGoesFromALinesStart() {
        // 20 characters against 19: the newest 9 are "333\n4444\n", kept from the first whole line.
        assertEquals("4444\n", newestLog("1111\n2222\n3333\n", "4444\n", max = 19))
    }
}
