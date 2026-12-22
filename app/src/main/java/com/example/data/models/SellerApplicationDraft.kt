package com.example.data.models

/** Complete editable draft for one BLINK Market seller application. */
data class SellerApplicationDraft(
    val storeName: String = "",
    val sellerKind: String = "individual",
    val logoUrl: String = "",
    val bannerUrl: String = "",
    val description: String = "",
    val state: String = "",
    val city: String = "",
    val university: String = "",
    val pickupLocation: String = "",
    val categories: List<String> = emptyList(),
    val offersDelivery: Boolean = false,
    val offersPickup: Boolean = true,
    val deliveryAreas: List<String> = emptyList(),
    val deliveryFee: Long = 0L,
    val operatingHours: String = "",
    val phone: String = "",
    val whatsapp: String = "",
    val showPhone: Boolean = false,
    val showWhatsapp: Boolean = false
)
