// Receives forwarded ShamCash notifications (SMS / push text) and asks the database to match them.
// Authentication: shared secret in the x-webhook-secret header (no user JWT is involved).
import { createClient } from "npm:@supabase/supabase-js@2";

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });

// Constant-time comparison so the webhook secret cannot be recovered through timing differences.
function safeEqual(a: string, b: string): boolean {
  const enc = new TextEncoder();
  const x = enc.encode(a), y = enc.encode(b);
  let diff = x.length ^ y.length;
  for (let i = 0; i < Math.max(x.length, y.length); i++) diff |= (x[i] ?? 0) ^ (y[i] ?? 0);
  return diff === 0;
}

// Payment reference issued by the database when the top-up request is created: "NO-" + 4 characters.
const REFERENCE_RE = /\bNO-[A-Z0-9]{4}\b/i;
// Amounts such as 145,350 / 10.37 / 500.
const AMOUNT_RE = /\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?/g;

Deno.serve(async (req) => {
  if (req.method !== "POST") return json({ error: "POST required" }, 405);

  const expectedSecret = Deno.env.get("SHAM_WEBHOOK_SECRET") ?? "";
  const providedSecret = req.headers.get("x-webhook-secret") ?? "";
  if (!expectedSecret || !safeEqual(providedSecret, expectedSecret)) {
    return json({ error: "Unauthorized" }, 401);
  }

  let body: any;
  try { body = await req.json(); } catch { return json({ error: "Invalid JSON body" }, 400); }

  const rawText = String(body?.text ?? body?.notification ?? "").trim().slice(0, 1000);
  if (!rawText) return json({ error: "Notification text required" }, 400);

  // The reference is mandatory. Without it the notification cannot be tied to one request.
  const referenceMatch = REFERENCE_RE.exec(rawText);
  if (!referenceMatch) return json({ status: "ignored", reason: "no_reference" });
  const reference = referenceMatch[0].toUpperCase();

  // Currency markers. Default is SYP; a USD request never matches a SYP notification because the
  // database also requires the payment method to match the currency.
  const currency = /\$|USD|دولار/i.test(rawText) ? "USD" : "SYP";

  // Candidate amounts, with the reference code removed so its digits are not read as money.
  const textWithoutReference = rawText.replace(REFERENCE_RE, " ");
  const candidates = [...new Set(
    Array.from(textWithoutReference.matchAll(AMOUNT_RE))
      .map((m) => Number(m[0].replace(/,/g, "")))
      .filter((n) => Number.isFinite(n) && n > 0),
  )].slice(0, 5);
  if (candidates.length === 0) return json({ status: "ignored", reason: "no_amount" });
  if (candidates.length > 1) return json({ status: "ignored", reason: "ambiguous_multiple_amounts" });

  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !serviceKey) {
    console.error("sham-auto-webhook: missing SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY");
    return json({ error: "Server misconfigured" }, 500);
  }
  const admin = createClient(url, serviceKey, { auth: { persistSession: false, autoRefreshToken: false } });

  // The database requires reference AND amount AND currency to match an open request. Trying the
  // amounts found in the text is therefore safe: a wrong amount just returns no_matching_open_request.
  for (const amount of candidates) {
    const { data, error } = await admin.rpc("sham_auto_match_and_approve", {
      p_paid_amount: amount,
      p_currency: currency,
      p_reference_code: reference,
      p_raw_notification: rawText.slice(0, 500),
    });
    if (error) {
      console.error("sham_auto_match_and_approve failed", error.message);
      return json({ status: "error" }, 500);
    }
    const outcome = data as { matched?: boolean; reason?: string } | null;
    // Stop on any terminal outcome. Business outcomes return 200 so the forwarder does not retry.
    if (outcome?.matched === true || outcome?.reason === "above_auto_limit" || outcome?.reason === "replay") {
      return json({ status: "ok", result: outcome });
    }
  }
  return json({ status: "ignored", reason: "no_matching_open_request" });
});
