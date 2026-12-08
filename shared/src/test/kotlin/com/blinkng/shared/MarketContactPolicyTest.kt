package com.blinkng.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarketContactPolicyTest {
    @Test fun normalizesCommonNigerianFormats() {
        assertEquals("2348012345678", MarketContactPolicy.normalizeNigerianWhatsapp("2348012345678"))
        assertEquals("2348012345678", MarketContactPolicy.normalizeNigerianWhatsapp("08012345678"))
        assertEquals("2348012345678", MarketContactPolicy.normalizeNigerianWhatsapp("8012345678"))
        assertEquals("", MarketContactPolicy.normalizeNigerianWhatsapp("123"))
    }

    @Test fun messageIncludesTitlePriceAndLink() {
        val message = MarketContactPolicy.whatsappMessage("iPhone 12", 250_000, "https://blink.com.ng/m/abc")
        assertEquals(
            "Hi, I saw your iPhone 12 (₦250,000) on Blink. Is it still available? https://blink.com.ng/m/abc",
            message
        )
    }

    @Test fun whatsappUrlIsEmptyForInvalidNumber() {
        assertEquals("", MarketContactPolicy.whatsappUrl("not-a-number", "Item", 1000, "https://blink.com.ng/m/x"))
    }

    @Test fun whatsappUrlEncodesMessageForValidNumber() {
        val url = MarketContactPolicy.whatsappUrl("08012345678", "iPhone 12", 250_000, "https://blink.com.ng/m/abc")
        assertTrue(url.startsWith("https://wa.me/2348012345678?text="))
        assertTrue(url.contains("iPhone"))
    }

    @Test fun visibleChannelsRespectsReachabilityAndDefaults() {
        assertEquals(
            listOf(MarketContactChannel.BLINK_CHAT, MarketContactChannel.WHATSAPP),
            MarketContactPolicy.visibleChannels(emptyList(), hasUsername = true, hasWhatsapp = true)
        )
        assertEquals(
            listOf(MarketContactChannel.BLINK_CHAT),
            MarketContactPolicy.visibleChannels(MarketContactChannel.DEFAULT, hasUsername = true, hasWhatsapp = false)
        )
    }
}
