package app.phonedive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeroTrustSafetyTest {
    @Test fun yoloCannotAutoApproveIrreversibleOrSensitiveActions() {
        assertTrue(Safety.requiresExplicitApproval("send a WhatsApp message"))
        assertTrue(Safety.requiresExplicitApproval("pay this bill"))
        assertTrue(Safety.requiresExplicitApproval("delete this account"))
        assertTrue(Safety.requiresExplicitApproval("enter password"))
        assertTrue(Safety.requiresExplicitApproval("system permission"))
    }

    @Test fun reversibleNavigationDoesNotRequireExplicitApproval() {
        assertFalse(Safety.requiresExplicitApproval("open YouTube"))
        assertFalse(Safety.requiresExplicitApproval("scroll down"))
        assertFalse(Safety.requiresExplicitApproval("download app"))
    }
}
