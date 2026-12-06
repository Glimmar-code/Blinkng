package com.blinkng.shared

import java.net.URLEncoder
import java.text.NumberFormat
import java.util.Locale

/** Contact channels a seller can enable per Market listing. Names match the database check constraint. */
object MarketContactChannel {
    const val BLINK_CHAT = "blink_chat"
    const val WHATSAPP = "whatsapp"
    const val PHONE = "phone"
    val DEFAULT = listOf(BLINK_CHAT, WHATSAPP)
}

/**
 * Shared Android/Windows Market contact rules: Nigerian WhatsApp number normalization,
 * the prefilled WhatsApp message, and which contact channels are shown for a listing.
 * Backend RLS and `record_market_contact` remain authoritative for contact-intent counting;
 * this policy only decides what the client shows and what link it opens.
 */
object MarketContactPolicy {
    /** Accepts 234XXXXXXXXXX, 0XXXXXXXXXX or XXXXXXXXXX and returns the 234-prefixed form, or "" if invalid. */
    fun normalizeNigerianWhatsapp(raw: String): String {
        val digits = raw.filter(Char::isDigit)
        return when {
            digits.length == 13 && digits.startsWith("234") -> digits
            digits.length == 11 && digits.startsWith("0") -> "234" + digits.drop(1)
            digits.length == 10 -> "234" + digits
            else -> ""
        }
    }

    /** "Hi, I saw your {title} (₦{price}) on Blink. Is it still available? {link}" */
    fun whatsappMessage(title: String, price: Long, link: String): String {
        val formatted = NumberFormat.getNumberInstance(Locale.US).format(price)
        return "Hi, I saw your ${title.trim()} (₦$formatted) on Blink. Is it still available? ${link.trim()}".trim()
    }

    /** Full wa.me URL with the prefilled message, or "" if the number can't be normalized. */
    fun whatsappUrl(rawNumber: String, title: String, price: Long, link: String): String {
        val number = normalizeNigerianWhatsapp(rawNumber)
        if (number.isBlank()) return ""
        val text = URLEncoder.encode(whatsappMessage(title, price, link), "UTF-8")
        return "https://wa.me/$number?text=$text"
    }

    /** Channels to show: what the seller enabled, limited to what is actually reachable right now. */
    fun visibleChannels(enabled: List<String>, hasUsername: Boolean, hasWhatsapp: Boolean): List<String> =
        (enabled.ifEmpty { MarketContactChannel.DEFAULT }).filter {
            when (it) {
                MarketContactChannel.BLINK_CHAT -> hasUsername
                MarketContactChannel.WHATSAPP -> hasWhatsapp
                else -> false // phone is reserved until a verified-phone display rule exists
            }
        }
}
