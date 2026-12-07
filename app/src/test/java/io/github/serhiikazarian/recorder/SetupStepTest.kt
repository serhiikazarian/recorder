package io.github.serhiikazarian.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupStepTest {
    private val unset = BackgroundStatus(
        microphone = false,
        earlier = false,
        earlierFound = true,
        notifications = false,
        pill = false,
        unrestrictedBattery = false,
        backgroundRestricted = true,
    )

    @Test
    fun pointsToTheFirstSettingStillOffInTheGuidesOrder() {
        assertEquals(SetupStep.MICROPHONE, unset.next)
        assertEquals(SetupStep.EARLIER, unset.copy(microphone = true).next)
        assertEquals(SetupStep.ACTIVITY, unset.copy(microphone = true, earlier = true).next)
        val restrictionsLifted = unset.copy(microphone = true, earlierFound = false, backgroundRestricted = false)
        assertEquals(SetupStep.BATTERY, restrictionsLifted.next)
        assertEquals(SetupStep.PILL, BackgroundStatus(pill = false).next)
    }

    @Test
    fun pointsNowhereWhenEverythingKnownIsOn() {
        assertNull(BackgroundStatus().next)
        // No earlier recordings found and no Live updates switch on this phone: nothing to point to.
        assertNull(BackgroundStatus(earlier = false, pill = null).next)
    }
}
