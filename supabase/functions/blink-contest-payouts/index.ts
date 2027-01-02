import { json, preflight } from "../_shared/blink_paystack.ts";

/**
 * Contest cash claims and Paystack bank transfers were retired.
 * Historical ledger rows are retained for audit; no bank details are accepted here.
 */
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return preflight();
  if (req.method !== "POST") return json({ error: "METHOD_NOT_ALLOWED" }, 405);
  return json({
    error: "CONTEST_CASH_PAYOUTS_REMOVED",
    message: "Contest bank-account claims and Paystack transfers are no longer available. Contact BLINK Admin for prize arrangements.",
  }, 410);
});
