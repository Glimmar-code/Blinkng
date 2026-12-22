package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.supabase.BlinkContestService
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun BlinkContestPrizeClaimDialog(
    api: BlinkContestService,
    prize: JSONObject,
    onDismiss: () -> Unit,
    onSubmitted: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var banks by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var banksLoading by remember { mutableStateOf(true) }
    var bankQuery by remember { mutableStateOf("") }
    var selectedBankCode by remember { mutableStateOf("") }
    var selectedBankName by remember { mutableStateOf("") }
    var bankMenuOpen by remember { mutableStateOf(false) }
    var accountNumber by remember { mutableStateOf("") }
    var resolvedAccountName by remember { mutableStateOf("") }
    var confirmedAccountName by remember { mutableStateOf("") }
    var resolvedMaskedAccount by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var complete by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        api.payoutBanks().onSuccess { rows ->
            banks = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
        }.onFailure { error = it.message ?: "Bank list is unavailable." }
        banksLoading = false
    }

    val prizeId = prize.optString("prize_id")
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Claim your BLINK prize") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    prize.optString("contest_title") + " · Place #" + prize.optInt("place"),
                    fontWeight = FontWeight.SemiBold
                )
                Text("Prize: ₦" + prize.optLong("amount_ngn").toString(),
                    fontWeight = FontWeight.Bold)
                Text("Choose your receiving bank and enter the account number belonging to you.")
                if (banksLoading) {
                    CircularProgressIndicator()
                } else {
                    OutlinedTextField(
                        value = bankQuery,
                        onValueChange = { bankQuery = it; bankMenuOpen = true },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Search Nigerian banks") },
                        placeholder = { Text("Start typing a bank name") },
                        singleLine = true,
                        enabled = !busy
                    )
                    DropdownMenu(
                        expanded = bankMenuOpen,
                        onDismissRequest = { bankMenuOpen = false }
                    ) {
                        banks.filter {
                            it.optString("name").contains(bankQuery, ignoreCase = true)
                        }.take(15).forEach { bank ->
                            DropdownMenuItem(
                                text = { Text(bank.optString("name")) },
                                onClick = {
                                    selectedBankName = bank.optString("name")
                                    selectedBankCode = bank.optString("code")
                                    bankQuery = selectedBankName
                                    bankMenuOpen = false
                                    resolvedAccountName = ""
                                    resolvedMaskedAccount = ""
                                }
                            )
                        }
                    }
                }
                if (selectedBankCode.isNotBlank()) {
                    Text("Selected bank: $selectedBankName")
                }
                OutlinedTextField(
                    value = accountNumber,
                    onValueChange = {
                        accountNumber = it.filter(Char::isDigit).take(10)
                        resolvedAccountName = ""
                        confirmedAccountName = ""
                        resolvedMaskedAccount = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("10-digit account number") },
                    singleLine = true,
                    enabled = !busy
                )
                if (resolvedAccountName.isNotBlank()) {
                    Text("Paystack verified account name", fontWeight = FontWeight.SemiBold)
                    Text(resolvedAccountName)
                    Text("Receiving account: $resolvedMaskedAccount · $selectedBankName")
                    OutlinedTextField(
                        value = confirmedAccountName,
                        onValueChange = { confirmedAccountName = it.take(120) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Type the account name to confirm") },
                        singleLine = true,
                        enabled = !busy
                    )
                    Text("BLINK compares this confirmation with the name returned by Paystack before saving the claim.")
                }
                error?.let { Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error) }
                Text(
                    "Your full account number is sent securely to Paystack for verification and recipient creation. BLINK does not save it or put it in chat or notifications. BLINK stores only the Paystack recipient code and masked account details.",
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                )
                if (complete) Text("Your claim is submitted. It is awaiting BLINK Finance approval.")
            }
        },
        confirmButton = {
            if (complete) {
                TextButton(onClick = onDismiss) { Text("Done") }
            } else if (resolvedAccountName.isNotBlank()) {
                Button(
                    enabled = !busy && selectedBankCode.isNotBlank() && accountNumber.length == 10 &&
                        confirmedAccountName.isNotBlank(),
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            api.submitPrizeClaim(
                                prizeId, selectedBankCode, selectedBankName,
                                accountNumber, confirmedAccountName
                            ).onSuccess {
                                complete = true
                                onSubmitted()
                            }.onFailure {
                                error = it.message ?: "The prize claim could not be saved."
                            }
                            busy = false
                        }
                    }
                ) {
                    if (busy) CircularProgressIndicator()
                    else Text("Confirm and submit claim")
                }
            } else {
                Button(
                    enabled = !busy && !banksLoading && selectedBankCode.isNotBlank() &&
                        accountNumber.length == 10,
                    onClick = {
                        busy = true
                        error = null
                        scope.launch {
                            api.resolvePrizeAccount(
                                prizeId, selectedBankCode, selectedBankName, accountNumber
                            ).onSuccess {
                                resolvedAccountName = it.optString("account_name")
                                confirmedAccountName = ""
                                resolvedMaskedAccount = it.optString("masked_account")
                            }.onFailure {
                                error = it.message ?: "Paystack could not verify this bank account."
                            }
                            busy = false
                        }
                    }
                ) {
                    if (busy) CircularProgressIndicator()
                    else Text("Verify account")
                }
            }
        },
        dismissButton = {
            if (!complete) TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") }
        }
    )
}
