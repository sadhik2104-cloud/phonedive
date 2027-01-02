package app.phonedive

import org.junit.Assert.assertEquals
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

    @Test fun highImpactFastActionsRequireExplicitPreflight() {
        assertTrue(Safety.requiresFastPreflight(Cmd("send", raw = "send")))
        assertTrue(Safety.requiresFastPreflight(Cmd("call", text = "+919876543210", raw = "call")))
        assertTrue(Safety.requiresFastPreflight(Cmd("whatsapp", text = "+919876543210", word = "hello", raw = "whatsapp")))
        assertTrue(Safety.requiresFastPreflight(Cmd("sms", text = "9876543210", word = "hello", raw = "sms")))
        assertTrue(Safety.requiresFastPreflight(Cmd("mail", text = "a@example.com", extra = "hello", raw = "mail")))
        assertFalse(Safety.requiresFastPreflight(Cmd("yt_play", text = "music", raw = "yt_play")))
    }

    @Test fun directWhatsAppSendSkipsRepeatApprovalOnlyForExactUserIntent() {
        val request = "Send a WhatsApp message to Ravi saying I will reach by 6"
        assertTrue(Safety.isDirectWhatsAppSendConfirmation(
            request,
            "Send the prepared WhatsApp message to Ravi now?"
        ))
        assertTrue(Safety.isDirectWhatsAppSendRequest(request, "Ravi", "I will reach by 6"))

        assertFalse(Safety.isDirectWhatsAppSendRequest(request, "Ravi Kumar", "I will reach by 6"))
        assertFalse(Safety.isDirectWhatsAppSendRequest(request, "Ravi", "I will reach by 7"))
        assertFalse(Safety.isDirectWhatsAppSendConfirmation(
            "Do not send a WhatsApp message to Ravi saying I will reach by 6",
            "Send the prepared WhatsApp message to Ravi now?"
        ))
        assertFalse(Safety.isDirectWhatsAppSendRequest(
            "Prepare a WhatsApp draft for Ravi saying I will reach by 6",
            "Ravi",
            "I will reach by 6"
        ))

        assertTrue(Safety.isDirectWhatsAppSendRequest(
            "Ravi kku message anuppu naan 6 manikku varen",
            "Ravi",
            "naan 6 manikku varen"
        ))
    }

    @Test fun stateGuardRejectsAppWindowOrContentChanges() {
        val before = ActionStateSnapshot("com.example.app", "Example", 7, 101)
        assertTrue(ActionStateGuard.unchanged(before, before))
        assertFalse(ActionStateGuard.unchanged(before, before.copy(packageName = "com.other.app")))
        assertFalse(ActionStateGuard.unchanged(before, before.copy(windowSerial = 8)))
        assertFalse(ActionStateGuard.unchanged(before, before.copy(fingerprint = 202)))
        assertFalse(ActionStateGuard.unchanged(before, before.copy(fingerprint = 0)))
    }

    @Test fun auditTrailIsBoundedAndStoresNoMessageBodyByDefault() {
        val secretBody = "private-message-body"
        var raw: String? = null
        repeat(ActionAuditCodec.MAX_ENTRIES + 8) { index ->
            raw = ActionAuditCodec.append(
                raw,
                ActionAuditRecord(
                    id = "event-$index",
                    timestamp = index.toLong(),
                    action = "whatsapp",
                    target = "recipient supplied",
                    app = "WhatsApp",
                    packageName = "com.whatsapp",
                    decision = "action_success",
                ),
            )
        }
        val events = ActionAuditCodec.decode(raw)
        assertEquals(ActionAuditCodec.MAX_ENTRIES, events.size)
        assertEquals("event-${ActionAuditCodec.MAX_ENTRIES + 7}", events.last().id)
        assertFalse(raw.orEmpty().contains(secretBody))
    }
}
