package app.notibridge

import app.notibridge.ui.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationAndSecurityTest {
    @Test
    fun screenEncodeDecodeRoundTripsAllVariants() {
        val all = listOf(
            Screen.Onboarding,
            Screen.Home,
            Screen.Activity,
            Screen.ActivityDetail("ev-123"),
            Screen.Apps,
            Screen.Rules,
            Screen.RuleEdit(null),
            Screen.RuleEdit("rule-42"),
            Screen.Destinations,
            Screen.DestinationEdit(null),
            Screen.DestinationEdit("dest-99"),
            Screen.Settings,
            Screen.Diagnostics,
            Screen.License,
        )
        all.forEach { screen ->
            assertEquals(screen, Screen.decode(screen.encode()))
        }
        assertEquals(Screen.Home, Screen.decode("unknown_value"))
    }

    @Test
    fun secureFlagProtectsNotificationAndWebhookSecretScreens() {
        assertTrue(Screen.Activity.requiresSecureFlag())
        assertTrue(Screen.ActivityDetail("id").requiresSecureFlag())
        assertTrue(Screen.RuleEdit("id").requiresSecureFlag())
        assertTrue(Screen.Destinations.requiresSecureFlag())
        assertTrue(Screen.DestinationEdit("id").requiresSecureFlag())
        assertTrue(Screen.Onboarding.requiresSecureFlag())

        assertFalse(Screen.Home.requiresSecureFlag())
        assertFalse(Screen.Apps.requiresSecureFlag())
        assertFalse(Screen.Rules.requiresSecureFlag())
        assertFalse(Screen.Settings.requiresSecureFlag())
        assertFalse(Screen.Diagnostics.requiresSecureFlag())
        assertFalse(Screen.License.requiresSecureFlag())
    }
}
