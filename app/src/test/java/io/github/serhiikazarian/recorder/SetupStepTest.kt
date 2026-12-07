package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupStepTest {
    private val unset = BackgroundStatus(
        microphone = false,
        earlier = false,
        notifications = false,
        pill = false,
        unrestrictedBattery = false,
        backgroundRestricted = true,
    )

    @Test
    fun pointsToTheFirstSettingStillOffInTheGuidesOrder() {
        assertEquals(SetupStep.ACTIVITY, unset.next)
        val restrictionsLifted = unset.copy(backgroundRestricted = false)
        assertEquals(SetupStep.MICROPHONE, restrictionsLifted.next)
        assertEquals(SetupStep.EARLIER, restrictionsLifted.copy(microphone = true).next)
        assertEquals(SetupStep.BATTERY, restrictionsLifted.copy(microphone = true, earlier = null).next)
        assertEquals(SetupStep.PILL, BackgroundStatus(pill = false).next)
    }

    @Test
    fun pointsNowhereWhenEverythingKnownIsOn() {
        assertNull(BackgroundStatus().next)
        // No earlier recordings and no Live updates switch on this phone: nothing to point to.
        assertNull(BackgroundStatus(earlier = null, pill = null).next)
    }

    @Test
    fun namesTheMakersWhoseOwnBatterySaverTheAppCannotRead() {
        assertEquals(Maker.SAMSUNG, Maker.of("samsung"))
        assertEquals(Maker.XIAOMI, Maker.of("Xiaomi"))
        assertEquals(Maker.XIAOMI, Maker.of("POCO"))
        assertEquals(Maker.HUAWEI, Maker.of("HONOR"))
        assertEquals(Maker.OTHER, Maker.of("vivo"))
        // Serj's OnePlus and stock Android: the guide's own rows cover them.
        assertNull(Maker.of("OnePlus"))
        assertNull(Maker.of("Google"))
    }
}
