package com.example.notification

import com.blinkng.shared.notification.*
import org.junit.Assert.*
import org.junit.Test

class BlinkAdminAnnouncementDraftTest {
    @Test fun validImmediateAnnouncementUsesCombinedDelivery() {
        val message = BlinkAdminAnnouncementDraft(title = "Release", body = "New version available")
        assertNull(message.validate())
        assertEquals("Release — New version available", message.formattedMessage())
        assertEquals(BlinkAnnouncementDelivery.BOTH, message.delivery)
        assertTrue(message.canPublishWithExistingBackend())
    }

    @Test fun unsupportedSingleChannelAndScheduledModesCannotPublish() {
        val inAppOnly = BlinkAdminAnnouncementDraft(
            "New", "Features", delivery = BlinkAnnouncementDelivery.IN_APP
        )
        val pushOnly = BlinkAdminAnnouncementDraft(
            "New", "Features", delivery = BlinkAnnouncementDelivery.PUSH
        )
        val scheduled = BlinkAdminAnnouncementDraft(
            "New", "Features", delivery = BlinkAnnouncementDelivery.BOTH, sendLater = true
        )

        assertFalse(inAppOnly.canPublishWithExistingBackend())
        assertFalse(pushOnly.canPublishWithExistingBackend())
        assertFalse(scheduled.canPublishWithExistingBackend())
        assertTrue(inAppOnly.unavailableReason()!!.contains("combined"))
        assertTrue(scheduled.unavailableReason()!!.contains("scheduler"))
    }

    @Test fun protectAudienceAgainstEmptyOrUnselectedUser() {
        assertNotNull(BlinkAdminAnnouncementDraft(
            "Title", "Message", audience = BlinkAnnouncementAudience.USER
        ).validate())
        val selected = BlinkAdminAnnouncementDraft(
            "Title", "Message", audience = BlinkAnnouncementAudience.USER,
            userId = "00112233-4455-6677-8899-aabbccddeeff"
        )
        assertNull(selected.validate())
        assertNotNull(selected.copy(audience = BlinkAnnouncementAudience.UNIVERSITY).validate())
    }

    @Test fun preventEmptyOversizedBroadcast() {
        assertNotNull(BlinkAdminAnnouncementDraft("", "Body").validate())
        assertNotNull(BlinkAdminAnnouncementDraft("Title", " ").validate())
        assertNotNull(BlinkAdminAnnouncementDraft("Title", "a".repeat(2000)).validate())
    }
}
