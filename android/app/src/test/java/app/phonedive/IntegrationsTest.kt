package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IntegrationsTest {
    @Test
    fun parsesSmartHomeOnOffAndTogglePhrases() {
        assertEquals(
            HomeAssistantCommand("living room light", "on"),
            HomeAssistantVoiceCommand.parse("turn on the living room light")
        )
        assertEquals(
            HomeAssistantCommand("bedroom fan", "off"),
            HomeAssistantVoiceCommand.parse("turn bedroom fan off")
        )
        assertEquals(
            HomeAssistantCommand("desk lamp", "toggle"),
            HomeAssistantVoiceCommand.parse("desk lamp toggle")
        )
        assertEquals(
            HomeAssistantCommand("hall light", "on"),
            HomeAssistantVoiceCommand.parse("hall light on pannu")
        )
    }

    @Test
    fun refusesBroadOrUnrelatedCommands() {
        assertNull(HomeAssistantVoiceCommand.parse("turn off all lights"))
        assertNull(HomeAssistantVoiceCommand.parse("open YouTube"))
        assertNull(HomeAssistantVoiceCommand.parse("turn on everything"))
    }
}
