package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.models.kNigerianStatesList
import com.example.data.models.NigerianUniversities
import com.blinkng.shared.discovery.BlinkUniversitySearch
import com.example.ui.theme.BlinkPink

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BecomeSellerScreen(
    onBack: () -> Unit,
    onSuccess: (storeName: String, phone: String, whatsapp: String, state: String, city: String, university: String, sellerKind: String, businessDescription: String, productCategories: List<String>, delivery: Boolean, pickup: Boolean, policiesAccepted: Boolean) -> Unit,
    initialStoreName: String = "",
    initialPhone: String = "",
    initialWhatsapp: String = "",
    isVerified: Boolean = false,
    initialUniversity: String = "",
    initialLocation: String = "",
    isSubmitting: Boolean = false,
    isDark: Boolean
) {
    var storeName by remember(initialStoreName) { mutableStateOf(initialStoreName) }
    var phone by remember(initialPhone) { mutableStateOf(initialPhone) }
    var whatsapp by remember(initialWhatsapp) { mutableStateOf(initialWhatsapp) }
    val initialLocationParts = remember(initialLocation) {
        initialLocation.split(",").map(String::trim).filter(String::isNotBlank)
    }
    val initialLocationState = initialLocationParts.lastOrNull()
        ?.takeIf { it in kNigerianStatesList }
    val initialLocationCity = if (initialLocationState != null)
        initialLocationParts.dropLast(1).joinToString(", ") else initialLocation.trim()
    var selectedState by remember(initialLocation) { mutableStateOf(initialLocationState.orEmpty()) }
    var city by remember(initialLocation) { mutableStateOf(initialLocationCity) }
    var university by remember(initialUniversity) {
        mutableStateOf(BlinkUniversitySearch.canonical(initialUniversity) ?: initialUniversity)
    }
    var universityDropdownOpen by remember { mutableStateOf(false) }
    var universitySearch by remember { mutableStateOf("") }
    var sellerKind by remember { mutableStateOf("individual") }
    var businessDescription by remember { mutableStateOf("") }
    val selectedProductCategories = remember { mutableStateListOf("Electronics") }
    var offersDelivery by remember { mutableStateOf(false) }
    var offersPickup by remember { mutableStateOf(true) }
    var agreedToTerms by remember { mutableStateOf(false) }
    var stateDropdownOpen by remember { mutableStateOf(false) }
    var showSellerIntro by rememberSaveable { mutableStateOf(true) }

    val phoneDigits = phone.filter(Char::isDigit)
    val whatsappDigits = whatsapp.filter(Char::isDigit)
    val canonicalUniversity = remember(university) {
        BlinkUniversitySearch.canonical(university)
    }

    // Everything that still blocks registration, in the order the form shows it.
    val missing = buildList {
        if (storeName.trim().length < 2) add("store name")
        if (phoneDigits.length !in 10..15) add("phone number")
        if (whatsappDigits.length !in 10..15) add("WhatsApp number")
        if (selectedState.isBlank()) add("state")
        if (canonicalUniversity == null) add("university (pick it from the list)")
        if (city.trim().length < 2) add("campus or area")
        if (businessDescription.trim().length !in 20..1000) add("store description (20+ characters)")
        if (selectedProductCategories.isEmpty() || selectedProductCategories.size > 6) add("1–6 product categories")
        if (!offersDelivery && !offersPickup) add("pickup or delivery")
        if (!agreedToTerms) add("policy agreement")
    }
    val canSubmit = missing.isEmpty() && isVerified && !isSubmitting

    if (showSellerIntro) {
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text("Open a Market store") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Registration is free. You need an active Blue or Gold verification badge.")
                    Text(
                        "BLINK reviews every store before listings go live. Verification alone does not approve a store.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = { showSellerIntro = false }) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = onBack) { Text("Not now") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Become a Market Seller", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack, enabled = !isSubmitting) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 100.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text("Storefront details", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            }

            if (!isVerified) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "An active Blue or Gold badge is required. Get verified or renew your badge, then come back to register.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = storeName,
                    onValueChange = { if (it.length <= 80) storeName = it },
                    label = { Text("Business / Store name") },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next,
                        autoCorrectEnabled = true
                    ),
                    singleLine = true,
                    shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                OutlinedTextField(
                    value = phone,
                    onValueChange = { if (it.length <= 20) phone = it },
                    label = { Text("Contact phone number") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone,
                        imeAction = ImeAction.Next
                    ),
                    singleLine = true,
                    isError = phone.isNotBlank() && phoneDigits.length !in 10..15,
                    supportingText = if (phone.isNotBlank() && phoneDigits.length !in 10..15) {
                        { Text("Enter 10 to 15 digits") }
                    } else null,
                    shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                OutlinedTextField(
                    value = whatsapp,
                    onValueChange = { if (it.length <= 20) whatsapp = it },
                    label = { Text("WhatsApp number") },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Phone,
                        imeAction = ImeAction.Next
                    ),
                    singleLine = true,
                    isError = whatsapp.isNotBlank() && whatsappDigits.length !in 10..15,
                    supportingText = if (whatsapp.isNotBlank() && whatsappDigits.length !in 10..15) {
                        { Text("Enter 10 to 15 digits") }
                    } else null,
                    shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                    modifier = Modifier.fillMaxWidth()
                )
                if (whatsapp.isBlank() && phoneDigits.length in 10..15) {
                    TextButton(onClick = { whatsapp = phone }) { Text("Use my phone number") }
                }
            }

            item {
                ExposedDropdownMenuBox(
                    expanded = stateDropdownOpen,
                    onExpandedChange = { stateDropdownOpen = !stateDropdownOpen }
                ) {
                    OutlinedTextField(
                        value = selectedState,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("State") },
                        placeholder = { Text("Choose state") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = stateDropdownOpen) },
                        shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor()
                    )
                    ExposedDropdownMenu(
                        expanded = stateDropdownOpen,
                        onDismissRequest = { stateDropdownOpen = false }
                    ) {
                        kNigerianStatesList.forEach { state ->
                            DropdownMenuItem(
                                text = { Text(state) },
                                onClick = {
                                    selectedState = state
                                    stateDropdownOpen = false
                                }
                            )
                        }
                    }
                }
            }

            item {
                val cleanSearch = universitySearch.trim()
                val matches = if (cleanSearch.isBlank()) {
                    NigerianUniversities.all
                } else {
                    BlinkUniversitySearch.search(cleanSearch, limit = 80)
                }
                val universityInvalid = !universityDropdownOpen && university.isNotBlank() && canonicalUniversity == null
                ExposedDropdownMenuBox(
                    expanded = universityDropdownOpen,
                    onExpandedChange = { universityDropdownOpen = !universityDropdownOpen }
                ) {
                    OutlinedTextField(
                        value = if (universityDropdownOpen) universitySearch else (canonicalUniversity ?: university),
                        onValueChange = {
                            universitySearch = it.take(80)
                            universityDropdownOpen = true
                        },
                        label = { Text("University • ${NigerianUniversities.all.size} institutions") },
                        placeholder = { Text("Search by name or acronym, e.g. FUTA") },
                        isError = universityInvalid,
                        supportingText = if (universityInvalid) {
                            { Text("Pick your university from the list") }
                        } else null,
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = universityDropdownOpen)
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().menuAnchor()
                    )
                    ExposedDropdownMenu(
                        expanded = universityDropdownOpen,
                        onDismissRequest = { universityDropdownOpen = false }
                    ) {
                        if (matches.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text("No matching university. Try the full name.") },
                                onClick = { universityDropdownOpen = false }
                            )
                        } else {
                            matches.forEach { entry ->
                                DropdownMenuItem(
                                    text = { Text(entry) },
                                    onClick = {
                                        university = entry
                                        universitySearch = entry
                                        universityDropdownOpen = false
                                    }
                                )
                            }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = city,
                    onValueChange = { if (it.length <= 120) city = it },
                    label = { Text("Campus / City / Hostel area") },
                    placeholder = { Text("e.g. FUTA South Gate") },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                        autoCorrectEnabled = true
                    ),
                    singleLine = true,
                    shape = RoundedCornerShape(MarketTokens.ButtonRadius),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                Text("Seller type", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sellerKind == "individual",
                        onClick = { sellerKind = "individual" },
                        label = { Text("Individual") }
                    )
                    FilterChip(
                        selected = sellerKind == "business",
                        onClick = { sellerKind = "business" },
                        label = { Text("Business") }
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = businessDescription,
                    onValueChange = { businessDescription = it.take(1000) },
                    label = { Text("About your store") },
                    supportingText = { Text("At least 20 characters • ${businessDescription.length}/1000") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                var categoryMenuExpanded by remember { mutableStateOf(false) }
                ExposedDropdownMenuBox(
                    expanded = categoryMenuExpanded,
                    onExpandedChange = { categoryMenuExpanded = !categoryMenuExpanded }
                ) {
                    OutlinedTextField(
                        value = selectedProductCategories.joinToString(" · "),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Product categories (select up to 6)") },
                        supportingText = { Text("${selectedProductCategories.size}/6 selected") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryMenuExpanded) },
                        modifier = Modifier.fillMaxWidth().menuAnchor()
                    )
                    ExposedDropdownMenu(
                        expanded = categoryMenuExpanded,
                        onDismissRequest = { categoryMenuExpanded = false }
                    ) {
                        com.example.data.models.kMarketCategoriesList.drop(1).forEach { category ->
                            val selected = category.name in selectedProductCategories
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = selected, onCheckedChange = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(category.name)
                                    }
                                },
                                onClick = {
                                    if (selected) {
                                        selectedProductCategories.remove(category.name)
                                    } else if (selectedProductCategories.size < 6) {
                                        selectedProductCategories.add(category.name)
                                    }
                                },
                                enabled = selected || selectedProductCategories.size < 6
                            )
                        }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Campus pickup", modifier = Modifier.weight(1f), fontSize = 15.sp)
                    Switch(checked = offersPickup, onCheckedChange = { offersPickup = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Delivery available", modifier = Modifier.weight(1f), fontSize = 15.sp)
                    Switch(checked = offersDelivery, onCheckedChange = { offersDelivery = it })
                }
                Text(
                    "Your phone and WhatsApp numbers may be visible to signed-in buyers on your listings.",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            item {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isSubmitting) { agreedToTerms = !agreedToTerms }
                ) {
                    Checkbox(
                        checked = agreedToTerms,
                        onCheckedChange = { agreedToTerms = it },
                        enabled = !isSubmitting,
                        colors = CheckboxDefaults.colors(checkedColor = BlinkPink)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        "I agree to the Market seller, prohibited-item and safety policies.",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }

            item {
                Column {
                    Button(
                        onClick = {
                            onSuccess(
                                storeName.trim(),
                                phone.trim(),
                                whatsapp.trim(),
                                selectedState,
                                city.trim(),
                                (canonicalUniversity ?: university).trim(),
                                sellerKind,
                                businessDescription.trim(),
                                selectedProductCategories.toList(),
                                offersDelivery,
                                offersPickup,
                                agreedToTerms
                            )
                        },
                        enabled = canSubmit,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(MarketTokens.PillRadius),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("become_seller_register_btn")
                    ) {
                        if (isSubmitting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.Black
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Registering…", fontWeight = FontWeight.Black)
                        } else {
                            Text(
                                if (isVerified) "Register as seller" else "Verify your account to continue",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                    if (isVerified && !isSubmitting && missing.isNotEmpty()) {
                        Text(
                            "Still needed: " + missing.joinToString(", "),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .testTag("become_seller_missing_hint")
                        )
                    }
                }
            }
        }
    }
}
