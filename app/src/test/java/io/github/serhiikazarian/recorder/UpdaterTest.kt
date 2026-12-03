package io.github.serhiikazarian.recorder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun newerMinor() = assertTrue(Updater.isNewer("1.9", "1.8"))

    @Test fun twoDigitMinor() = assertTrue(Updater.isNewer("1.10", "1.9"))

    @Test fun same() = assertFalse(Updater.isNewer("1.9", "1.9"))

    @Test fun older() = assertFalse(Updater.isNewer("1.8", "1.9"))

    @Test fun tagPrefix() = assertTrue(Updater.isNewer("v2.0", "1.9"))

    @Test fun extraPart() = assertTrue(Updater.isNewer("1.9.1", "1.9"))

    @Test fun trailingZero() = assertFalse(Updater.isNewer("1.9.0", "1.9"))
}
