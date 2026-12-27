import { createClient } from "npm:@supabase/supabase-js@2";
// admin-sync-binance-addresses
// Fetches deposit addresses for every network from the Binance relay (POST /deposit-addresses,
// HMAC-signed) and stores them through admin_set_binance_deposit_addresses.
//
// min_deposit is NOT taken from the relay. It is owned by app_settings and this sync never changes it.
//
// Callers (verify_jwt is off, so the function checks identity itself):
//   1) Scheduled job: header x-cron-secret matching Vault secret binance_sync_cron_secret.
//      Never overwrites a stored address with a different one.
//   2) Admin user: Authorization Bearer <JWT of an is_admin user>. Changes to a stored address
//      need { confirm_changes: true } in the body.
// Body: { dry_run?: boolean, confirm_changes?: boolean }
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-client-info, x-cron-secret",
  "Access-Control-Allow-Methods": "POST, OPTIONS"
};
const reply = (body, status = 200)=>new Response(JSON.stringify(body), {
    status,
    headers: {
      ...corsHeaders,
      "Content-Type": "application/json"
    }
  });
const NETWORKS = [
  "BEP20",
  "TRC20",
  "ERC20",
  "POLYGON"
];
// Address formats per network
const FORMAT = {
  BEP20: /^0x[0-9a-fA-F]{40}$/,
  ERC20: /^0x[0-9a-fA-F]{40}$/,
  POLYGON: /^0x[0-9a-fA-F]{40}$/,
  TRC20: /^T[1-9A-HJ-NP-Za-km-z]{33}$/
};
const B58 = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
function base58Decode(s) {
  let n = 0n;
  for (const c of s){
    const idx = B58.indexOf(c);
    if (idx < 0) throw new Error("bad base58");
    n = n * 58n + BigInt(idx);
  }
  let hex = n.toString(16);
  if (hex.length % 2) hex = "0" + hex;
  const body = n === 0n ? [] : Array.from({
    length: hex.length / 2
  }, (_, i)=>parseInt(hex.slice(i * 2, i * 2 + 2), 16));
  const leadingZeros = s.length - s.replace(/^1+/, "").length;
  return new Uint8Array([
    ...new Array(leadingZeros).fill(0),
    ...body
  ]);
}
async function sha256(data) {
  return new Uint8Array(await crypto.subtle.digest("SHA-256", data));
}
// TRON base58check: 25 bytes = 0x41 prefix + 20-byte hash + 4-byte checksum (double SHA-256).
async function isValidTronAddress(addr) {
  if (!FORMAT.TRC20.test(addr)) return false;
  let bytes;
  try {
    bytes = base58Decode(addr);
  } catch  {
    return false;
  }
  if (bytes.length !== 25 || bytes[0] !== 0x41) return false;
  const payload = bytes.slice(0, 21);
  const hash = await sha256(await sha256(payload));
  for(let i = 0; i < 4; i++)if (hash[i] !== bytes[21 + i]) return false;
  return true;
}
function required(name) {
  const v = Deno.env.get(name);
  if (!v) throw new Error(`Missing server secret: ${name}`);
  return v;
}
async function hmacHex(secret, data) {
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(secret), {
    name: "HMAC",
    hash: "SHA-256"
  }, false, [
    "sign"
  ]);
  const buf = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(data));
  return Array.from(new Uint8Array(buf)).map((b)=>b.toString(16).padStart(2, "0")).join("");
}
// Throws with a code-only reason (never includes secrets or response bodies).
async function relayDepositAddresses() {
  const base = (Deno.env.get("RELAY_URL") ?? "").replace(/\/+$/, "");
  const secret = (Deno.env.get("RELAY_SECRET") ?? "").trim();
  if (!base || !secret) throw new Error("relay_not_configured");
  const body = JSON.stringify({
    networks: [
      ...NETWORKS
    ]
  });
  const ts = Date.now();
  const sig = await hmacHex(secret, `${ts}.${body}`);
  const res = await fetch(`${base}/deposit-addresses`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-Relay-Timestamp": String(ts),
      "X-Relay-Signature": sig
    },
    body,
    signal: AbortSignal.timeout(15000)
  });
  if (!res.ok) throw new Error(`relay_http_${res.status}`);
  const data = await res.json();
  if (!data || data.ok !== true) throw new Error("relay_bad_response");
  return data;
}
Deno.serve(async (req)=>{
  if (req.method === "OPTIONS") return new Response("ok", {
    headers: corsHeaders
  });
  if (req.method !== "POST") return reply({
    error: "method_not_allowed"
  }, 405);
  try {
    const url = required("SUPABASE_URL");
    const secretMap = Deno.env.get("SUPABASE_SECRET_KEYS") ? JSON.parse(required("SUPABASE_SECRET_KEYS")) : null;
    const serviceKey = secretMap?.default ?? required("SUPABASE_SERVICE_ROLE_KEY");
    const serviceClient = createClient(url, serviceKey, {
      auth: {
        persistSession: false,
        autoRefreshToken: false
      }
    });
    let body = {};
    try {
      body = await req.json();
    } catch  {
      body = {};
    }
    const dryRun = body?.dry_run === true;
    const confirmChanges = body?.confirm_changes === true;
    // ---- Identify the caller ----
    const cronSecret = req.headers.get("x-cron-secret") ?? "";
    let mode;
    let adminClient = null;
    if (cronSecret) {
      const { data: ok, error: cErr } = await serviceClient.rpc("binance_sync_check_cron", {
        p_secret: cronSecret
      });
      if (cErr) throw cErr;
      if (ok !== true) return reply({
        error: "unauthorized"
      }, 401);
      mode = "cron";
    } else {
      const authHeader = req.headers.get("Authorization") ?? "";
      if (!authHeader.startsWith("Bearer ")) return reply({
        error: "unauthorized"
      }, 401);
      const publishableKey = JSON.parse(required("SUPABASE_PUBLISHABLE_KEYS")).default;
      const userClient = createClient(url, publishableKey, {
        global: {
          headers: {
            Authorization: authHeader
          }
        },
        auth: {
          persistSession: false,
          autoRefreshToken: false
        }
      });
      const { data: userData, error: userErr } = await userClient.auth.getUser(authHeader.slice(7));
      if (userErr || !userData.user) return reply({
        error: "unauthorized"
      }, 401);
      const { data: isAdmin, error: adminErr } = await userClient.rpc("is_admin");
      if (adminErr) throw adminErr;
      if (isAdmin !== true) return reply({
        error: "admin_only"
      }, 403);
      mode = "admin";
      adminClient = userClient;
    }
    // ---- Fetch from the relay ----
    let relay;
    try {
      relay = await relayDepositAddresses();
    } catch (e) {
      const reason = e.message;
      console.error("relay unavailable", reason);
      return reply({
        status: "relay_unavailable",
        reason,
        message: "تعذّر الاتصال بالـ Relay الآن، حاول لاحقاً."
      }, 502);
    }
    // ---- Validate each network ----
    const usable = {};
    const skipped = {};
    for (const net of NETWORKS){
      const entry = relay?.addresses?.[net];
      const address = String(entry?.address ?? "").trim();
      const tag = String(entry?.tag ?? "").trim();
      if (!address) {
        skipped[net] = "missing";
        continue;
      }
      if (!FORMAT[net].test(address)) {
        skipped[net] = "invalid_format";
        continue;
      }
      if (net === "TRC20" && !await isValidTronAddress(address)) {
        skipped[net] = "invalid_checksum";
        continue;
      }
      if (tag !== "") {
        skipped[net] = "has_memo_tag";
        continue;
      }
      usable[net] = address;
    }
    // BEP20 is the legacy primary: it must be present or the whole run fails.
    if (!usable.BEP20) {
      return reply({
        status: "invalid_address",
        message: "الـ Relay لم يُرجع عنوان BEP20 صالحاً.",
        skipped
      }, 502);
    }
    // ---- Compare with what is stored ----
    const { data: current, error: readErr } = await serviceClient.from("app_settings").select("binance_bep20_address, binance_trc20_address, binance_erc20_address, binance_polygon_address, min_deposit").eq("singleton", true).maybeSingle();
    if (readErr) throw readErr;
    // min_deposit stays as stored: this sync never sets it.
    const minDeposit = Number(current?.min_deposit ?? 0);
    const storedMap = {
      BEP20: current?.binance_bep20_address ?? null,
      TRC20: current?.binance_trc20_address ?? null,
      ERC20: current?.binance_erc20_address ?? null,
      POLYGON: current?.binance_polygon_address ?? null
    };
    const changed = {};
    for (const net of NETWORKS){
      const f = usable[net];
      const s = storedMap[net];
      // TRON is case-sensitive; EVM addresses compare case-insensitively
      const same = net === "TRC20" ? s === f : (s ?? "").toLowerCase() === (f ?? "").toLowerCase();
      if (f && s && !same) changed[net] = {
        stored: s,
        fetched: f
      };
    }
    const hasChanges = Object.keys(changed).length > 0;
    if (dryRun) {
      return reply({
        ok: true,
        dry_run: true,
        mode,
        addresses: usable,
        skipped,
        changed: Object.keys(changed)
      });
    }
    // Safety: an unattended job never replaces a stored address with a different one.
    if (mode === "cron" && hasChanges) {
      console.error("binance deposit addresses changed from relay; refusing automatic overwrite", Object.keys(changed).join(","));
      return reply({
        ok: false,
        status: "address_changed",
        message: "عناوين من Binance تختلف عن المحفوظة. لم يُحفظ شيء؛ يحتاج مراجعة مشرف.",
        networks: Object.keys(changed)
      }, 409);
    }
    // Admins must confirm any address change, because it redirects where user deposits go.
    if (mode === "admin" && hasChanges && !confirmChanges) {
      return reply({
        ok: false,
        status: "confirmation_required",
        message: "هناك تغييرات على عناوين الإيداع. راجعها ثم أرسل confirm_changes: true.",
        changed
      }, 409);
    }
    // ---- Save all usable networks ----
    // min_deposit is passed back as the stored value, so the RPC leaves it unchanged.
    const rpcClient = mode === "admin" ? adminClient : serviceClient;
    const payload = {};
    for (const net of NETWORKS)if (usable[net]) payload[net] = usable[net];
    const { data: saved, error: saveErr } = await rpcClient.rpc("admin_set_binance_deposit_addresses", {
      p_addresses: payload,
      p_min_deposit: minDeposit
    });
    if (saveErr) {
      console.error("save failed", saveErr.message);
      return reply({
        status: "save_failed",
        message: saveErr.message
      }, 400);
    }
    return reply({
      ok: true,
      dry_run: false,
      mode,
      saved: Object.keys(payload),
      skipped,
      min_deposit: minDeposit,
      previous: saved?.previous ?? null
    });
  } catch (error) {
    console.error("admin-sync-binance-addresses error", error?.message ?? error);
    return reply({
      error: "internal_error",
      message: "تعذّر تنفيذ المزامنة مؤقتاً."
    }, 500);
  }
});
