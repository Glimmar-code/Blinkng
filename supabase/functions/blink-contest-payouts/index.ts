import { createClient } from "npm:@supabase/supabase-js@2";
import { currentUser, json, preflight, paystackApi, serviceClient } from "../_shared/blink_paystack.ts";

const uuid = (value: unknown): value is string =>
  typeof value === "string" &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);

function userClient(req: Request) {
  return createClient(
    Deno.env.get("SUPABASE_URL")!,
    Deno.env.get("SUPABASE_ANON_KEY")!,
    {
      global: { headers: { Authorization: req.headers.get("authorization") || "" } },
      auth: { autoRefreshToken: false, persistSession: false },
    },
  );
}

function maskedAccount(number: string) {
  return "••••" + number.slice(-4);
}

function normalizeName(value: string) {
  return value.normalize("NFKC").toLocaleUpperCase("en-NG")
    .replace(/[^A-Z0-9]+/g, " ").trim().replace(/\s+/g, " ");
}

function safeError(error: unknown) {
  // Never log request bodies, account numbers, names, or Paystack recipient payloads.
  console.error("blink-contest-payouts: provider or ledger operation failed");
  return json({ error: "PAYOUT_REQUEST_COULD_NOT_BE_COMPLETED" }, 503);
}

async function runtimeFlags() {
  const { data, error } = await serviceClient().rpc("get_blink_contest_payout_runtime_flags");
  if (error || !data) return { claimsEnabled: false, payoutsEnabled: false };
  return {
    claimsEnabled: data.claims_enabled === true,
    payoutsEnabled: data.payouts_enabled === true,
  };
}

async function financePayoutsEnabled() {
  const flags = await runtimeFlags();
  return Deno.env.get("BLINK_CONTEST_PAYOUTS_ENABLED") === "true" && flags.payoutsEnabled;
}

async function claimsEnabled() {
  const flags = await runtimeFlags();
  return Deno.env.get("BLINK_CONTEST_CLAIMS_ENABLED") === "true" && flags.claimsEnabled;
}

async function bankCatalog() {
  const raw = await paystackApi("bank?country=nigeria&perPage=200");
  const rows = Array.isArray(raw) ? raw : [];
  return rows.filter((bank: any) =>
    bank && typeof bank.name === "string" && typeof bank.code === "string" &&
    bank.currency === "NGN" && bank.active !== false
  );
}

async function resolvePaystackAccount(accountNumber: string, bankCode: string) {
  const resolved = await paystackApi(
    "bank/resolve?account_number=" + encodeURIComponent(accountNumber) +
      "&bank_code=" + encodeURIComponent(bankCode),
  );
  if (typeof resolved?.account_name !== "string" ||
      resolved.account_name.trim().length < 2) {
    throw new Error("BANK_RESOLUTION_INVALID");
  }
  const providerNumber = String(resolved.account_number || accountNumber).replace(/\D/g, "");
  if (providerNumber !== accountNumber) throw new Error("BANK_ACCOUNT_MISMATCH");
  return {
    accountName: resolved.account_name.trim(),
    accountNumber: providerNumber,
  };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return preflight();
  if (req.method !== "POST") return json({ error: "METHOD_NOT_ALLOWED" }, 405);
  const user = await currentUser(req);
  if (!user) return json({ error: "SIGN_IN_REQUIRED" }, 401);

  let body: Record<string, unknown>;
  try {
    body = await req.json();
  } catch {
    return json({ error: "INVALID_JSON" }, 400);
  }

  const action = String(body.action || "");
  const caller = userClient(req);
  const service = serviceClient();

  try {
    if (action === "banks") {
      if (!await claimsEnabled()) return json({ error: "PRIZE_CLAIMS_NOT_ENABLED" }, 503);
      const banks = (await bankCatalog())
        .map((bank: any) => ({ name: bank.name, code: bank.code }))
        .sort((a: any, b: any) => a.name.localeCompare(b.name));
      return json({ banks });
    }

    if (action === "resolve_account" || action === "submit_claim") {
      if (!await claimsEnabled()) return json({ error: "PRIZE_CLAIMS_NOT_ENABLED" }, 503);
      if (!uuid(body.prizeId) || typeof body.bankCode !== "string" ||
          typeof body.accountNumber !== "string") {
        return json({ error: "INVALID_CLAIM_DETAILS" }, 400);
      }
      const bankCode = body.bankCode.trim();
      const accountNumber = body.accountNumber.replace(/\D/g, "");
      if (!/^[A-Za-z0-9_-]{2,20}$/.test(bankCode) || !/^\d{10}$/.test(accountNumber)) {
        return json({ error: "CHECK_BANK_AND_10_DIGIT_ACCOUNT_NUMBER" }, 400);
      }
      const bank = (await bankCatalog()).find((item: any) => String(item.code) === bankCode);
      if (!bank) return json({ error: "SELECT_A_VALID_NIGERIAN_BANK" }, 400);

      const { data: prize, error: prizeError } = await caller.rpc(
        "get_blink_contest_prize_claim_context",
        { p_prize_id: body.prizeId },
      );
      if (prizeError || !prize || prize.user_id !== user.id ||
          prize.payment_status === "paid" || ["approved","submitted","processing","paid"].includes(String(prize.claim_status || ""))) {
        return json({ error: "PRIZE_NOT_CLAIMABLE" }, 409);
      }

      const resolved = await resolvePaystackAccount(accountNumber, bankCode);
      if (action === "resolve_account") {
        return json({
          account_name: resolved.accountName,
          masked_account: maskedAccount(accountNumber),
          bank_code: bankCode,
          bank_name: String(bank.name),
        });
      }

      const confirmedName = typeof body.confirmedAccountName === "string"
        ? body.confirmedAccountName.trim() : "";
      if (!confirmedName || normalizeName(confirmedName) !== normalizeName(resolved.accountName)) {
        return json({ error: "ACCOUNT_NAME_CONFIRMATION_MISMATCH", account_name: resolved.accountName }, 409);
      }
      const bankName = String(bank.name);

      const recipient = await paystackApi("transferrecipient", "POST", {
        type: "nuban",
        name: resolved.accountName,
        account_number: accountNumber,
        bank_code: bankCode,
        currency: "NGN",
        description: "BLINK Contest prize claim " + String(body.prizeId),
      });
      const recipientCode = String(recipient?.recipient_code || "");
      if (!/^RCP_[A-Za-z0-9]+$/.test(recipientCode) ||
          recipient?.currency !== "NGN" || recipient?.active !== true) {
        throw new Error("PAYSTACK_RECIPIENT_NOT_ACTIVE");
      }

      const { data: saved, error: saveError } = await service.rpc(
        "record_blink_contest_prize_claim",
        {
          p_prize_id: body.prizeId,
          p_user_id: user.id,
          p_bank_code: bankCode,
          p_bank_name: bankName,
          p_account_name: resolved.accountName,
          p_masked_account: maskedAccount(accountNumber),
          p_recipient_code: recipientCode,
        },
      );
      if (saveError) throw new Error("CLAIM_LEDGER_SAVE_FAILED");
      return json({
        status: "verified",
        prize_id: body.prizeId,
        account_name: resolved.accountName,
        bank_name: bankName,
        masked_account: maskedAccount(accountNumber),
        claim: saved,
      });
    }

    if (action === "approve") {
      if (!uuid(body.prizeId) || typeof body.reason !== "string") {
        return json({ error: "INVALID_FINANCE_APPROVAL" }, 400);
      }
      const { data, error } = await caller.rpc("admin_approve_blink_contest_payout", {
        p_prize_id: body.prizeId,
        p_reason: body.reason.trim(),
      });
      if (error) return json({ error: "FINANCE_APPROVAL_REJECTED" }, 403);
      return json(data);
    }

    if (action === "execute") {
      if (!uuid(body.prizeId)) return json({ error: "INVALID_PRIZE_ID" }, 400);
      if (!await financePayoutsEnabled()) return json({ error: "AUTOMATIC_CONTEST_PAYOUTS_DISABLED" }, 503);
      // Finance permission is enforced again by this user-scoped RPC.
      const { data: request, error: requestError } = await caller.rpc(
        "get_blink_contest_payout_transfer_request", { p_prize_id: body.prizeId },
      );
      if (requestError || !request) return json({ error: "PAYOUT_NOT_APPROVED" }, 409);

      // Reserve a unique, monotonically numbered provider reference before network I/O.
      // If Paystack times out, reconcile this reference; never blindly issue another transfer.
      const { data: locked, error: lockError } = await service.rpc(
        "mark_blink_contest_payout_submitted", { p_prize_id: body.prizeId },
      );
      if (lockError || !locked?.reference) return json({ error: "PAYOUT_ALREADY_SUBMITTED" }, 409);

      const transfer = await paystackApi("transfer", "POST", {
        source: "balance",
        amount: Number(locked.amount_kobo),
        currency: "NGN",
        recipient: String(locked.recipient_code),
        reference: String(locked.reference),
        reason: "BLINK Contest prize " + String(body.prizeId),
      });
      const { error: processingError } = await service.rpc(
        "mark_blink_contest_payout_processing",
        { p_prize_id: body.prizeId, p_transfer_id: String(transfer?.id || "") },
      );
      if (processingError) throw new Error("PAYOUT_PROCESSING_LEDGER_FAILED");
      return json({ status: "processing", reference: locked.reference, prize_id: body.prizeId });
    }

    if (action === "reconcile") {
      if (!uuid(body.prizeId)) return json({ error: "INVALID_PRIZE_ID" }, 400);
      const { data: payouts, error: listError } = await caller.rpc(
        "admin_list_blink_contest_payouts", { p_status: null, p_limit: 200 },
      );
      if (listError || !Array.isArray(payouts)) return json({ error: "FINANCE_ACCESS_REQUIRED" }, 403);
      const row = payouts.find((item: any) => item.prize_id === body.prizeId);
      if (!row || typeof row.transfer_reference !== "string" ||
          !/^blink-contest-[0-9a-f]{32}-[1-9][0-9]*$/.test(row.transfer_reference)) {
        return json({ error: "TRANSFER_REFERENCE_NOT_FOUND" }, 404);
      }
      const verified = await paystackApi(
        "transfer/verify/" + encodeURIComponent(row.transfer_reference),
      );
      const expectedMode = Deno.env.get("PAYSTACK_EXPECTED_DOMAIN") || "test";
      if (!verified || verified.reference !== row.transfer_reference ||
          verified.domain !== expectedMode || verified.currency !== "NGN" ||
          Number(verified.amount) !== Number(row.amount_ngn) * 100) {
        return json({ error: "PROVIDER_TRANSFER_MISMATCH" }, 409);
      }
      const status = String(verified.status || "").toLowerCase();
      if (status !== "success" && status !== "failed" && status !== "reversed") {
        return json({ status: "processing", prize_id: body.prizeId });
      }
      const { data, error } = await service.rpc("reconcile_blink_contest_payout", {
        p_reference: row.transfer_reference,
        p_provider_status: status,
        p_transfer_id: String(verified.id || ""),
      });
      if (error) throw new Error("PAYOUT_RECONCILIATION_FAILED");
      return json(data);
    }

    return json({ error: "UNKNOWN_ACTION" }, 400);
  } catch (error) {
    return safeError(error);
  }
});
