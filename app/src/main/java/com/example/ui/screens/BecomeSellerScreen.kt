package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blinkng.shared.discovery.BlinkNigerianUniversities
import com.blinkng.shared.discovery.BlinkUniversitySearch
import com.example.data.models.SellerApplicationDraft
import com.example.data.models.kNigerianStatesList
import com.example.ui.theme.BlinkPink

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BecomeSellerScreen(
    onBack: () -> Unit,
    onSave: (SellerApplicationDraft, Boolean) -> Unit,
    onRequestUniversity: (String, String, String) -> Unit,
    onAppeal: (String) -> Unit,
    initialStoreName: String = "",
    initialPhone: String = "",
    initialWhatsapp: String = "",
    initialUniversity: String = "",
    initialCityState: String = "",
    initialDraft: SellerApplicationDraft? = null,
    isVerified: Boolean = false,
    isSubmitting: Boolean = false,
    applicationStatus: String = "not_started",
    reviewReason: String = "",
    isDark: Boolean = true
) {
    val locationPrefill = remember(initialCityState, initialDraft) {
        val parts = initialCityState.split(",").map { it.trim() }.filter { it.isNotBlank() }
        val profileState = parts.lastOrNull()?.takeIf { item ->
            kNigerianStatesList.any { it.equals(item, ignoreCase = true) }
        }.orEmpty()
        val profileCity = if (profileState.isNotBlank()) parts.dropLast(1).joinToString(", ") else initialCityState
        (initialDraft?.city?.takeIf(String::isNotBlank) ?: profileCity) to
            (initialDraft?.state?.takeIf(String::isNotBlank) ?: profileState)
    }
    var step by remember { mutableIntStateOf(0) }
    var storeName by remember(initialStoreName, initialDraft) { mutableStateOf(initialDraft?.storeName?.ifBlank { initialStoreName } ?: initialStoreName) }
    var sellerKind by remember(initialDraft) { mutableStateOf(initialDraft?.sellerKind ?: "individual") }
    var logoUrl by remember(initialDraft) { mutableStateOf(initialDraft?.logoUrl.orEmpty()) }
    var bannerUrl by remember(initialDraft) { mutableStateOf(initialDraft?.bannerUrl.orEmpty()) }
    var description by remember(initialDraft) { mutableStateOf(initialDraft?.description.orEmpty()) }
    var selectedState by remember(locationPrefill) { mutableStateOf(locationPrefill.second) }
    var city by remember(locationPrefill) { mutableStateOf(locationPrefill.first) }
    var university by remember(initialUniversity, initialDraft) {
        val value = initialDraft?.university?.takeIf(String::isNotBlank) ?: initialUniversity
        mutableStateOf(BlinkUniversitySearch.canonical(value) ?: value)
    }
    var pickupLocation by remember(initialDraft) { mutableStateOf(initialDraft?.pickupLocation.orEmpty()) }
    var universitySearch by remember { mutableStateOf("") }
    var universityExpanded by remember { mutableStateOf(false) }
    var ownershipFilter by remember { mutableStateOf<BlinkNigerianUniversities.Ownership?>(null) }
    var categories by remember(initialDraft) { mutableStateOf(initialDraft?.categories?.toSet()?.ifEmpty { setOf("Electronics") } ?: setOf("Electronics")) }
    var offersDelivery by remember(initialDraft) { mutableStateOf(initialDraft?.offersDelivery ?: false) }
    var offersPickup by remember(initialDraft) { mutableStateOf(initialDraft?.offersPickup ?: true) }
    var deliveryAreas by remember(initialDraft) { mutableStateOf(initialDraft?.deliveryAreas?.joinToString(", ").orEmpty()) }
    var deliveryFee by remember(initialDraft) { mutableStateOf((initialDraft?.deliveryFee ?: 0L).toString()) }
    var operatingHours by remember(initialDraft) { mutableStateOf(initialDraft?.operatingHours.orEmpty()) }
    var phone by remember(initialPhone, initialDraft) { mutableStateOf(initialDraft?.phone?.ifBlank { initialPhone } ?: initialPhone) }
    var whatsapp by remember(initialWhatsapp, initialDraft) { mutableStateOf(initialDraft?.whatsapp?.ifBlank { initialWhatsapp } ?: initialWhatsapp) }
    var showPhone by remember(initialDraft) { mutableStateOf(initialDraft?.showPhone ?: false) }
    var showWhatsapp by remember(initialDraft) { mutableStateOf(initialDraft?.showWhatsapp ?: false) }
    var appealReason by remember { mutableStateOf("") }
    var stateExpanded by remember { mutableStateOf(false) }

    val catalogueCount = remember { BlinkNigerianUniversities.records.size }
    val canonicalUniversity = remember(university) { BlinkUniversitySearch.canonical(university) }
    val matchingUniversities = remember(universitySearch, ownershipFilter) {
        BlinkUniversitySearch.searchRecords(universitySearch, 120).filter {
            ownershipFilter == null || it.ownership == ownershipFilter
        }
    }
    val selectedCategories = categories.toList().sorted()
    val phoneDigits = phone.filter(Char::isDigit)
    val whatsappDigits = whatsapp.filter(Char::isDigit)
    val fee = deliveryFee.toLongOrNull()
    val areas = deliveryAreas.split(",", "\n", ";").map { it.trim() }.filter { it.isNotBlank() }.distinct()
    val locationValid = selectedState.isNotBlank() && city.trim().length >= 2 && !canonicalUniversity.isNullOrBlank()
    val fulfilmentValid = (offersDelivery || offersPickup) &&
        (!offersPickup || pickupLocation.trim().length >= 2) &&
        (!offersDelivery || (areas.isNotEmpty() && fee != null && fee >= 0)) &&
        (phone.isBlank() || phoneDigits.length in 10..15) &&
        (whatsapp.isBlank() || whatsappDigits.length in 10..15) &&
        (!showPhone || phoneDigits.length in 10..15) &&
        (!showWhatsapp || whatsappDigits.length in 10..15)
    val canSubmit = storeName.trim().length in 2..80 &&
        description.trim().length in 20..1000 && locationValid &&
        selectedCategories.isNotEmpty() && selectedCategories.size <= 6 &&
        fulfilmentValid && isVerified && !isSubmitting

    val draft = SellerApplicationDraft(
        storeName = storeName.trim(), sellerKind = sellerKind, logoUrl = logoUrl.trim(),
        bannerUrl = bannerUrl.trim(), description = description.trim(),
        state = selectedState, city = city.trim(), university = canonicalUniversity ?: university.trim(),
        pickupLocation = pickupLocation.trim(), categories = selectedCategories,
        offersDelivery = offersDelivery, offersPickup = offersPickup, deliveryAreas = areas,
        deliveryFee = fee ?: 0L, operatingHours = operatingHours.trim(), phone = phone.trim(),
        whatsapp = whatsapp.trim(), showPhone = showPhone, showWhatsapp = showWhatsapp
    )

    fun goNext() {
        when (step) {
            0 -> if (storeName.trim().length >= 2 && description.trim().length >= 20) step = 1
            1 -> if (locationValid) step = 2
            2 -> if (selectedCategories.isNotEmpty() && selectedCategories.size <= 6) step = 3
            3 -> if (fulfilmentValid) step = 4
        }
    }
    val titles = listOf("Store identity", "Location", "Products", "Fulfilment", "Review & submit")

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Become a Market Seller", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = { if (step > 0) step-- else onBack() }, enabled = !isSubmitting) {
                        Icon(Icons.Default.Close, contentDescription = if (step > 0) "Previous step" else "Close")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("STEP ${step + 1} OF 5", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(progress = (step + 1) / 5f, modifier = Modifier.fillMaxWidth())
            Text(titles[step], style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text("Save your progress as a draft. BLINK reviews every seller application before listings can go live.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            when (step) {
                0 -> {
                    Text("Tell buyers who you are and what your store offers.")
                    OutlinedTextField(storeName, { storeName = it.take(80) },
                        label = { Text("Store name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(sellerKind == "individual", { sellerKind = "individual" }, label = { Text("Individual") })
                        FilterChip(sellerKind == "business", { sellerKind = "business" }, label = { Text("Business") })
                    }
                    OutlinedTextField(logoUrl, { logoUrl = it.take(500) },
                        label = { Text("Store logo URL (optional, HTTPS)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(bannerUrl, { bannerUrl = it.take(500) },
                        label = { Text("Store banner URL (optional, HTTPS)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(description, { description = it.take(1000) },
                        label = { Text("Store description") },
                        supportingText = { Text("${description.length}/1000 · 20 characters minimum") },
                        minLines = 4, modifier = Modifier.fillMaxWidth())
                }
                1 -> {
                    Text("Your campus details are prefilled where they are available in your BLINK profile.")
                    ExposedDropdownMenuBox(expanded = stateExpanded, onExpandedChange = { stateExpanded = !stateExpanded }) {
                        OutlinedTextField(selectedState, {}, readOnly = true, label = { Text("State") },
                            placeholder = { Text("Choose your state") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(stateExpanded) },
                            modifier = Modifier.fillMaxWidth().menuAnchor())
                        ExposedDropdownMenu(stateExpanded, onDismissRequest = { stateExpanded = false }) {
                            kNigerianStatesList.forEach { state ->
                                DropdownMenuItem(text = { Text(state) }, onClick = {
                                    selectedState = state
                                    stateExpanded = false
                                })
                            }
                        }
                    }
                    OutlinedTextField(city, { city = it.take(120) }, label = { Text("City / campus / hostel area") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(pickupLocation, { pickupLocation = it.take(180) },
                        label = { Text("Pickup location (required if pickup is enabled)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("University catalogue · $catalogueCount institutions", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = universitySearch.ifBlank { university },
                        onValueChange = { universitySearch = it.take(100); universityExpanded = true },
                        label = { Text("Search university by full name or acronym") },
                        placeholder = { Text("FUTA, FUTO, UNILAG…") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(ownershipFilter == null, { ownershipFilter = null }, label = { Text("All") })
                        FilterChip(ownershipFilter == BlinkNigerianUniversities.Ownership.FEDERAL,
                            { ownershipFilter = BlinkNigerianUniversities.Ownership.FEDERAL }, label = { Text("Federal") })
                        FilterChip(ownershipFilter == BlinkNigerianUniversities.Ownership.STATE,
                            { ownershipFilter = BlinkNigerianUniversities.Ownership.STATE }, label = { Text("State") })
                        FilterChip(ownershipFilter == BlinkNigerianUniversities.Ownership.PRIVATE,
                            { ownershipFilter = BlinkNigerianUniversities.Ownership.PRIVATE }, label = { Text("Private") })
                    }
                    if (universityExpanded || universitySearch.isNotBlank()) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                            matchingUniversities.take(60).forEach { entry ->
                                TextButton(onClick = {
                                    university = entry.name
                                    universitySearch = ""
                                    universityExpanded = false
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(entry.name, fontWeight = FontWeight.Medium)
                                        Text("${entry.ownership.name.lowercase().replaceFirstChar { it.uppercase() }} · ${entry.state}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            if (matchingUniversities.isEmpty()) {
                                Text("No match in the bundled directory.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(
                                    enabled = universitySearch.trim().length >= 4 && selectedState.isNotBlank() && !isSubmitting,
                                    onClick = {
                                        onRequestUniversity(universitySearch.trim(), selectedState,
                                            ownershipFilter?.name?.lowercase() ?: "unknown")
                                        universityExpanded = false
                                    }
                                ) { Text("Request this university from BLINK") }
                            }
                        }
                    }
                    Text("Selected: ${canonicalUniversity ?: university.ifBlank { "Not selected" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (canonicalUniversity != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                }
                2 -> {
                    Text("Choose up to six categories that describe what your store sells.")
                    Text("${selectedCategories.size}/6 selected", style = MaterialTheme.typography.labelMedium)
                    com.example.data.models.kMarketCategoriesList.drop(1).forEach { category ->
                        FilterChip(
                            selected = category.name in categories,
                            onClick = {
                                categories = if (category.name in categories) categories - category.name
                                else if (categories.size < 6) categories + category.name else categories
                            },
                            label = { Text(category.name) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                3 -> {
                    Text("Choose how customers receive orders. In-app messaging is preferred.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Campus pickup", Modifier.weight(1f))
                        Switch(offersPickup, { offersPickup = it })
                    }
                    if (offersPickup) OutlinedTextField(pickupLocation, { pickupLocation = it.take(180) },
                        label = { Text("Pickup location") }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Delivery", Modifier.weight(1f))
                        Switch(offersDelivery, { offersDelivery = it })
                    }
                    if (offersDelivery) {
                        OutlinedTextField(deliveryAreas, { deliveryAreas = it.take(400) },
                            label = { Text("Delivery areas (separate with commas)") },
                            minLines = 2, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(deliveryFee, { deliveryFee = it.filter(Char::isDigit).take(9) },
                            label = { Text("Delivery fee (NGN)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Text("Quick opening-hours presets", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = operatingHours == "Mon–Fri, 9am–5pm",
                            onClick = { operatingHours = "Mon–Fri, 9am–5pm" },
                            label = { Text("Weekdays", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = operatingHours == "Mon–Sat, 9am–6pm",
                            onClick = { operatingHours = "Mon–Sat, 9am–6pm" },
                            label = { Text("Mon–Sat", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = operatingHours == "Daily, 10am–8pm",
                            onClick = { operatingHours = "Daily, 10am–8pm" },
                            label = { Text("Daily", fontSize = 11.sp) }
                        )
                    }
                    OutlinedTextField(
                        operatingHours,
                        { operatingHours = it.take(180) },
                        label = { Text("Operating hours (optional)") },
                        placeholder = { Text("e.g. Mon–Sat, 9am–6pm") },
                        supportingText = { Text("Choose a preset or enter your own opening hours. Buyers will see this on your store.") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Divider()
                    Text("Optional direct contact", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(phone, { phone = it.take(20) }, label = { Text("Phone number (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show phone to buyers", Modifier.weight(1f))
                        Switch(showPhone, { showPhone = it })
                    }
                    OutlinedTextField(whatsapp, { whatsapp = it.take(20) }, label = { Text("WhatsApp number (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true,
                        modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show WhatsApp to buyers", Modifier.weight(1f))
                        Switch(showWhatsapp, { showWhatsapp = it })
                    }
                    Text("Your numbers are private by default. Buyers can contact you inside BLINK without seeing them.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                4 -> {
                    Text("Review the information before sending it to BLINK for approval.")
                    listOf(
                        "Store" to storeName,
                        "Type" to sellerKind,
                        "Description" to description,
                        "Location" to listOf(city, selectedState).filter { it.isNotBlank() }.joinToString(", "),
                        "University" to (canonicalUniversity ?: university),
                        "Categories" to selectedCategories.joinToString(", "),
                        "Pickup" to if (offersPickup) pickupLocation else "Off",
                        "Delivery" to if (offersDelivery) "${areas.joinToString(", ")} · ₦${fee ?: 0}" else "Off",
                        "Hours" to operatingHours.ifBlank { "Not specified" },
                        "Contact visibility" to listOfNotNull(
                            if (showPhone) "Phone" else null,
                            if (showWhatsapp) "WhatsApp" else null
                        ).ifEmpty { listOf("In-app messaging only") }.joinToString(", ")
                    ).forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label, Modifier.width(108.dp), fontWeight = FontWeight.SemiBold)
                            Text(value.ifBlank { "Not provided" }, Modifier.weight(1f))
                        }
                    }
                    if (!isVerified) Text("An active Blue or Gold badge is required to submit. You can still save a draft.",
                        color = MaterialTheme.colorScheme.error)
                    if (applicationStatus != "not_started") Text("Application status: ${applicationStatus.replace('_', ' ')}",
                        fontWeight = FontWeight.SemiBold)
                    if (reviewReason.isNotBlank()) Text("BLINK review note: $reviewReason", color = MaterialTheme.colorScheme.error)
                    if (applicationStatus == "rejected") {
                        OutlinedTextField(appealReason, { appealReason = it.take(1000) },
                            label = { Text("Appeal reason (15–1000 characters)") }, minLines = 3,
                            modifier = Modifier.fillMaxWidth())
                        OutlinedButton(
                            enabled = appealReason.trim().length in 15..1000 && !isSubmitting,
                            onClick = { onAppeal(appealReason.trim()); appealReason = "" },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Appeal this decision") }
                    }
                }
            }

            if (step < 4) {
                val stepValid = when (step) {
                    0 -> storeName.trim().length >= 2 && description.trim().length >= 20
                    1 -> locationValid
                    2 -> selectedCategories.isNotEmpty() && selectedCategories.size <= 6
                    else -> fulfilmentValid
                }
                Button(onClick = ::goNext, enabled = !isSubmitting && stepValid, modifier = Modifier.fillMaxWidth()) {
                    Text("Continue")
                }
            } else {
                Button(onClick = { onSave(draft, true) }, enabled = canSubmit, modifier = Modifier.fillMaxWidth()) {
                    Text(if (isSubmitting) "Submitting…" else "Submit for BLINK approval")
                }
            }
            OutlinedButton(onClick = { onSave(draft, false) }, enabled = !isSubmitting, modifier = Modifier.fillMaxWidth()) {
                Text(if (isSubmitting) "Saving…" else "Save draft")
            }
            TextButton(onClick = onBack, enabled = !isSubmitting, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
        }
    }
}
