/* Number One — shared engine (Supabase, session guard, header, live balance) */
(function () {
  "use strict";

  var SUPABASE_URL = "https://rlxcsnposxvsyhwtmgbz.supabase.co";
  var SUPABASE_KEY = "sb_publishable_0JRFmUNoVPY-SJjde4UmRg_MiFs94lD";
  var SITE = "https://numberone-app.duckdns.org/";
  var APP_SCHEME = "numberone://login-callback";
  var AUTH_KEYS = ["code", "access_token", "refresh_token", "type", "error", "error_code", "error_description"];
  var PUBLIC_PAGES = ["auth.html"]; // every other page requires an active session
  var PENDING_REF_KEY = "no_pending_ref";
  var RECOVERY_KEY = "no_recovery_mode";   // password-reset flow in progress (this tab only)
  var RECOVERY_QS_KEY = "no_recovery_qs";  // original link params, used only for the optional Android deep link
  var RECOVERY_ERR_KEY = "no_recovery_err";
  var OAUTH_KEY = "no_oauth_pending"; // set just before redirecting to Google, cleared once the return is processed
  var NET_MSG = "تعذّر الاتصال بالخادم. تأكد من الإنترنت ثم أعد المحاولة.";

  var NAV = [
    { href: "index.html", label: "الرئيسية", icon: '<path d="M3 11l9-8 9 8v9a1 1 0 0 1-1 1h-5v-6H9v6H4a1 1 0 0 1-1-1z"/>' },
    { href: "calls.html", label: "المكالمات", icon: '<path d="M5 4h4l2 5-2.5 1.5a11 11 0 0 0 5 5L15 13l5 2v4a1 1 0 0 1-1 1A16 16 0 0 1 4 5a1 1 0 0 1 1-1z"/>' },
    { href: "messages.html", label: "الرسائل", icon: '<path d="M4 5h16v11H9l-5 4z"/>' },
    { href: "account.html", label: "حسابي", icon: '<circle cx="12" cy="8" r="4"/><path d="M4 21c0-4 4-6 8-6s8 2 8 6"/>' }
  ];

  var AR_ERR = {
    "Invalid login credentials": "البريد أو كلمة المرور غير صحيحة",
    "Email not confirmed": "لم يتم تأكيد البريد بعد. افتح الرسالة وأكّد البريد.",
    "User already registered": "هذا البريد مسجّل مسبقاً",
    "Password should be at least 6 characters": "كلمة المرور يجب أن تكون 6 أحرف على الأقل"
  };
  var ERR_PATTERNS = [
    [/different from the old|same as (the )?old|same_password|should be different/i, "كلمة المرور الجديدة يجب أن تختلف عن الحالية"],
    [/at least \d+ characters|too short|password.*short/i, "كلمة المرور قصيرة، يجب أن تكون 8 أحرف على الأقل"],
    [/weak|pwned|compromised|easy to guess|common password/i, "كلمة المرور ضعيفة، جرّب كلمة أقوى"],
    [/rate limit|too many/i, "طلبات كثيرة، انتظر دقيقة ثم أعد المحاولة"],
    [/security purposes|after \d+ seconds|seconds? before/i, "انتظر بضع ثوانٍ قبل إعادة المحاولة"],
    [/jwt|expired|session/i, "انتهت جلسة تسجيل الدخول، أعد الدخول"],
    [/row-level security|permission|not authorized|unauthori[sz]ed|forbidden/i, "لا تملك صلاحية لهذه العملية"],
    [/duplicate|already exists|already registered/i, "هذه البيانات مسجّلة مسبقاً"],
    [/invalid email|email address .* invalid/i, "البريد الإلكتروني غير صحيح"],
    [/not found|no rows/i, "العنصر المطلوب غير موجود"],
    [/maintenance/i, "الخدمة تحت الصيانة حالياً، حاول لاحقاً"],
    [/insufficient|balance/i, "رصيد غير كافٍ لإتمام العملية"],
    [/timeout|timed out/i, "انتهت مهلة الطلب، أعد المحاولة"],
    [/unavailable|temporarily/i, "الخدمة غير متوفرة حالياً، حاول بعد قليل"]
  ];

  // ---------- Helpers ----------
  function $(s, root) { return (root || document).querySelector(s); }
  function $$(s, root) { return Array.prototype.slice.call((root || document).querySelectorAll(s)); }
  function esc(v) {
    return String(v == null ? "" : v).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function fmt(n, d) { return Number(n || 0).toFixed(d == null ? 2 : d); }
  function hasArabic(t) { return /[\u0600-\u06FF]/.test(t); }
  function arErr(m) {
    if (!m) return "حدث خطأ، حاول لاحقاً";
    if (AR_ERR[m]) return AR_ERR[m];
    if (/fetch|network|NetworkError|Load failed/i.test(m)) return NET_MSG;
    if (hasArabic(m)) return m;
    for (var i = 0; i < ERR_PATTERNS.length; i++) if (ERR_PATTERNS[i][0].test(m)) return ERR_PATTERNS[i][1];
    return "حدث خطأ، حاول لاحقاً";
  }
  var toastTimer = null;
  function toast(msg, ok) {
    var t = $("#toast");
    if (!t) { t = document.createElement("div"); t.id = "toast"; t.setAttribute("role", "status"); document.body.appendChild(t); }
    t.textContent = msg;
    t.className = "toast show " + (ok === false ? "err" : "ok");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () { t.className = "toast"; }, 3800);
  }
  // Loading state for buttons; also blocks double taps while busy.
  function setBusy(btn, on, label) {
    if (!btn) return;
    if (on) {
      if (btn.disabled && !btn.classList.contains("is-loading")) return;
      if (!btn.dataset.label) btn.dataset.label = btn.innerHTML;
      btn.classList.add("is-loading");
      btn.disabled = true;
      btn.innerHTML = '<span class="spin" aria-hidden="true"></span><span>' + esc(label || "جارٍ التنفيذ…") + "</span>";
    } else {
      btn.classList.remove("is-loading");
      btn.disabled = false;
      if (btn.dataset.label) { btn.innerHTML = btn.dataset.label; delete btn.dataset.label; }
    }
  }
  function showAlert(sel, msg, ok) {
    var el = $(sel);
    if (!el) return;
    el.textContent = msg;
    el.className = "alert show " + (ok ? "ok" : "err");
  }
  function hideAlert(sel) { var el = $(sel); if (el) el.className = "alert"; }

  // ---------- Supabase ----------
  var sb = null, session = null, balanceTimer = null, readyResolve, oauthBusy = false;

  function oauthPending() {
    try { return sessionStorage.getItem(OAUTH_KEY) === "1"; } catch (e) { return false; }
  }
  function clearOauthFlag() {
    try { sessionStorage.removeItem(OAUTH_KEY); } catch (e) {}
  }
  var ready = new Promise(function (res) { readyResolve = res; });

  async function rpc(name, args) {
    var r = await sb.rpc(name, args || {});
    if (r.error) {
      // Business rejections (P0001 raised by our functions, not-found) are expected, so they are not logged as bugs.
      if (!EXPECTED_CODES[r.error.code || ""]) {
        reportError("SUPABASE_RPC", name + ": " + r.error.message,
          JSON.stringify({ code: r.error.code || "", details: r.error.details || "", hint: r.error.hint || "" }));
      }
      throw new Error(r.error.message);
    }
    return r.data;
  }
  // Edge functions: attaches the user's token when signed in; throws with e.code on HTTP errors.
  async function fn(name, body) {
    var headers = { "Content-Type": "application/json", apikey: SUPABASE_KEY };
    if (session && session.access_token) headers.Authorization = "Bearer " + session.access_token;
    var r;
    try {
      r = await fetch(SUPABASE_URL + "/functions/v1/" + name, { method: "POST", headers: headers, body: JSON.stringify(body || {}) });
    } catch (netErr) {
      reportError("EDGE_FN", name + ": network", netErr && netErr.message);
      throw netErr;
    }
    var j = await r.json().catch(function () { return {}; });
    if (!r.ok) {
      var e = new Error(j.error || j.message || "تعذّر إكمال الطلب");
      if (r.status >= 500) reportError("EDGE_FN", name + ": HTTP " + r.status, String(j.error || j.message || ""));
      e.code = j.code; e.status = r.status; e.body = j; throw e;
    }
    return j;
  }

  // ---------- Auth callback (password reset / email confirm) → forward to the mobile app ----------
  function handleCallback() {
    if (oauthPending()) return false; // Google return on the web: handled by boot()
    var qp = new URLSearchParams(location.search), hp = new URLSearchParams(location.hash.replace(/^#/, ""));
    if (isRecoveryUrl(qp, hp)) return false; // password reset is completed in the browser (auth.html), not in the app
    var isCallback = AUTH_KEYS.some(function (k) { return qp.has(k) || hp.has(k); });
    if (!isCallback) return false;
    var target = APP_SCHEME + location.search + location.hash;
    var box = document.createElement("div");
    box.className = "deeplink";
    box.innerHTML = '<div class="card"><div class="brand" style="justify-content:center"><span class="metal">Number One</span></div>' +
      '<h2 style="margin:14px 0 6px;font-size:18px">تم التحقق من الرابط</h2>' +
      '<p class="muted">جارٍ فتح التطبيق… إذا لم يُفتح تلقائياً اضغط الزر.</p>' +
      '<p style="margin-top:16px"><a class="btn block" href="' + esc(target) + '">فتح التطبيق</a></p></div>';
    document.body.appendChild(box);
    setTimeout(function () { location.href = target; }, 300);
    return true;
  }

  // ---------- Password recovery (browser-first) ----------
  function isRecoveryUrl(qp, hp) {
    return qp.get("mode") === "recovery" || qp.get("type") === "recovery" || hp.get("type") === "recovery";
  }
  function isRecovery() { try { return sessionStorage.getItem(RECOVERY_KEY) === "1"; } catch (e) { return false; } }
  function recoveryError() { try { return sessionStorage.getItem(RECOVERY_ERR_KEY) || ""; } catch (e) { return ""; } }
  function recoveryDeepLink() {
    try { var qs = sessionStorage.getItem(RECOVERY_QS_KEY); return qs ? APP_SCHEME + qs : ""; } catch (e) { return ""; }
  }
  function clearRecovery() {
    try { sessionStorage.removeItem(RECOVERY_KEY); sessionStorage.removeItem(RECOVERY_QS_KEY); sessionStorage.removeItem(RECOVERY_ERR_KEY); } catch (e) {}
  }
  // Called once on load. Turns the e-mail link into a short-lived session, then clears the tokens from the address bar.
  function startRecovery() {
    var qp = new URLSearchParams(location.search), hp = new URLSearchParams(location.hash.replace(/^#/, ""));
    if (!isRecoveryUrl(qp, hp)) return;
    try {
      sessionStorage.setItem(RECOVERY_KEY, "1");
      sessionStorage.setItem(RECOVERY_QS_KEY, location.search + location.hash);
    } catch (e) {}
    history.replaceState(null, "", location.pathname + "?mode=recovery");
    var fail = function () {
      try { sessionStorage.setItem(RECOVERY_ERR_KEY, "انتهت صلاحية رابط الاستعادة أو غير صالح. اطلب رابطاً جديداً."); } catch (e) {}
    };
    var at = hp.get("access_token"), rt = hp.get("refresh_token"), code = qp.get("code");
    if (hp.get("error") || hp.get("error_code") || qp.get("error")) { fail(); return; }
    if (at && rt) {
      sb.auth.setSession({ access_token: at, refresh_token: rt }).then(function (r) { if (r.error) fail(); }, fail);
    } else if (code) {
      sb.auth.exchangeCodeForSession(code).then(function (r) { if (r.error) fail(); }, fail);
    } else {
      fail();
    }
  }

  // ---------- Header & bottom nav ----------
  function currentPage() { return location.pathname.split("/").pop() || "index.html"; }
  function buildChrome() {
    var isAuth = currentPage() === "auth.html";
    var header = document.createElement("header");
    header.className = "topbar";
    header.innerHTML = '<div class="wrap topbar-in">' +
      '<a class="brand" href="index.html" aria-label="Number One">' +
      '<svg viewBox="0 0 48 48" aria-hidden="true"><path d="M24 3 43 13.5v21L24 45 5 34.5v-21z" fill="none" stroke="#E7C98C" stroke-width="2.4"/><path d="M17 33V15l14 18V15" fill="none" stroke="#E7C98C" stroke-width="3" stroke-linejoin="round" stroke-linecap="round"/></svg>' +
      '<span class="metal">Number One</span></a>' +
      '<div class="actions" id="hdrActions"></div></div>';
    document.body.insertBefore(header, document.body.firstChild);
    var nav = document.createElement("nav");
    nav.className = "bnav";
    nav.setAttribute("aria-label", "التنقل الرئيسي");
    var page = currentPage();
    nav.innerHTML = NAV.map(function (n) {
      var on = n.href === page;
      return '<a href="' + n.href + '"' + (on ? ' class="on" aria-current="page"' : "") + '>' +
        '<svg viewBox="0 0 24 24" aria-hidden="true">' + n.icon + "</svg><span>" + n.label + "</span></a>";
    }).join("");
    if (isAuth) { document.body.classList.add("auth-screen"); return; } // standalone sign-in screen: no bottom nav
    document.body.appendChild(nav);
  }
  function renderHeader() {
    var box = $("#hdrActions");
    if (box && currentPage() === "auth.html") { box.innerHTML = ""; box = null; }
    if (box) {
      if (session) {
        box.innerHTML = '<span class="chip" title="' + esc(session.user.email) + '"><small>الرصيد</small><b id="hdrBal">—</b></span>' +
          '<button type="button" class="btn sm ghost" id="btnLogout">تسجيل الخروج</button>';
        $("#btnLogout").addEventListener("click", logout);
      } else {
        box.innerHTML = '<a class="btn sm" href="auth.html"><span class="long">تسجيل الدخول / إنشاء حساب</span><span class="short">دخول</span></a>';
      }
    }
    $$("[data-when]").forEach(function (el) { el.hidden = el.dataset.when !== (session ? "user" : "guest"); });
  }

  // ---------- Live balance ----------
  async function refreshBalance() {
    if (!session) return;
    var el = $("#hdrBal");
    try {
      var rows = await rpc("wallet_get_my_summary");
      var s = rows && rows[0];
      if (el) el.textContent = fmt(s && s.balance) + " " + ((s && s.currency) || "USDT");
      document.dispatchEvent(new CustomEvent("no:balance", { detail: s || null }));
    } catch (e) { if (el) el.textContent = "—"; }
  }
  function startBalance() { stopBalance(); refreshBalance(); balanceTimer = setInterval(refreshBalance, 30000); }
  function stopBalance() { clearInterval(balanceTimer); balanceTimer = null; }
  document.addEventListener("visibilitychange", function () { if (!document.hidden && session) refreshBalance(); });

  // ---------- Route guard ----------
  function guard() {
    var page = currentPage();
    if (PUBLIC_PAGES.indexOf(page) === -1 && !session) {
      location.replace("auth.html?redirect=" + encodeURIComponent(page));
      return true;
    }
    if (session && isRecovery() && page !== "auth.html") {
      location.replace("auth.html?mode=recovery");
      return true;
    }
    if (page === "auth.html" && session && !isRecovery()) {
      var qs = new URLSearchParams(location.search);
      var n = qs.get("redirect") || qs.get("next");
      var ok = n && /^[a-z-]+\.html$/i.test(n) && n !== "auth.html";
      location.replace(ok ? n : "index.html");
      return true;
    }
    return false;
  }

  // ---------- Referral code captured at signup, applied once a session exists ----------
  function setPendingRef(code) { try { localStorage.setItem(PENDING_REF_KEY, code); } catch (e) {} }
  function applyPendingRef() {
    var code = null;
    try { code = localStorage.getItem(PENDING_REF_KEY); } catch (e) {}
    if (!code || !session) return;
    try { localStorage.removeItem(PENDING_REF_KEY); } catch (e) {}
    rpc("apply_referral_code", { p_code: code }).then(function (ok) {
      if (ok) toast("تم تطبيق رمز الإحالة", true);
    }).catch(function () {});
  }

  // ---------- Client error logger (→ app_error_logs through RPC log_web_error) ----------
  var ERR_SEEN = {}, ERR_WINDOW_MS = 60000;
  var EXPECTED_CODES = { P0001: 1, P0002: 1, PGRST116: 1 };
  function scrubLog(t) {
    return String(t == null ? "" : t)
      .replace(/eyJ[\w-]*\.[\w-]*\.[\w-]*/g, "[jwt]")
      .replace(/(password|token|secret|apikey|api_key|authorization)(["']?\s*[:=]\s*["']?)[^\s"',}&]+/gi, "$1$2[redacted]")
      .slice(0, 2000);
  }
  function reportError(category, title, detail) {
    try {
      if (!sb) return;
      var t = scrubLog(title).slice(0, 300);
      var now = Date.now();
      if (ERR_SEEN[t] && now - ERR_SEEN[t] < ERR_WINDOW_MS) return; // same message within a minute: once
      if (Object.keys(ERR_SEEN).length > 200) ERR_SEEN = {};
      ERR_SEEN[t] = now;
      var p = sb.rpc("log_web_error", {
        p_category: category,
        p_page: currentPage(),
        p_title: t,
        p_detail: scrubLog(detail),
        p_user_email: session && session.user ? (session.user.email || null) : null,
        p_app_version: "web-v6",
        p_device_info: scrubLog(navigator.userAgent).slice(0, 300)
      });
      if (p && p.catch) p.catch(function () {});
    } catch (e) { /* logging must never break the page */ }
  }
  window.addEventListener("error", function (e) {
    var msg = (e && (e.message || (e.error && e.error.message))) || "خطأ غير معروف";
    if (/ResizeObserver loop/i.test(msg)) return; // harmless browser noise
    reportError("JS_ERROR", msg, [e && e.filename, e && e.lineno, e && e.colno, e && e.error && e.error.stack].filter(Boolean).join(" | "));
  });
  window.addEventListener("unhandledrejection", function (e) {
    var r = e && e.reason;
    reportError("UNHANDLED_REJECTION", (r && r.message) || String(r || "unhandled rejection"), (r && r.stack) || "");
  });

  // ---------- Session state ----------
  function markReady() {
    if (document.documentElement.classList.contains("is-ready")) return;
    document.documentElement.classList.add("is-ready");
    readyResolve(session);
  }
  // ---------- Two-step verification (TOTP) gate ----------
  // A session at aal1 whose next level is aal2 means the user has an active authenticator and must enter its code.
  var mfaCheckedKey = null, mfaSeq = 0;
  function sessionKey(s) { return s ? String(s.access_token || "").slice(-24) : ""; }
  function finishSession(prevId) {
    if (guard()) return;
    var uid = session && session.user ? session.user.id : null;
    renderHeader();
    if (uid && uid !== prevId) { startBalance(); applyPendingRef(); }
    if (!uid && prevId) stopBalance();
    markReady();
  }
  function resolveMfa(seq, s, prevId) {
    var fail = function () {
      // Fail closed: if the assurance level cannot be read, do not let the session in.
      document.documentElement.dataset.mfa = "error";
      mfaCheckedKey = null;
      session = null;
      sb.auth.signOut().catch(function () {});
      toast("تعذّر التحقق من الحماية، سجّل الدخول مرة أخرى", false);
      finishSession(prevId);
    };
    sb.auth.mfa.getAuthenticatorAssuranceLevel().then(function (r) {
      if (seq !== mfaSeq) return; // a newer auth event superseded this check
      if (r.error || !r.data) return fail();
      var needed = r.data.currentLevel === "aal1" && r.data.nextLevel === "aal2";
      mfaCheckedKey = sessionKey(s);
      document.documentElement.dataset.mfa = needed ? "needed" : "ok";
      if (needed) {
        if (currentPage() === "auth.html") {
          document.dispatchEvent(new CustomEvent("no:mfa-required"));
          markReady();
        } else {
          location.replace("auth.html?mfa=1");
        }
        return;
      }
      finishSession(prevId);
    }, fail).catch(fail);
  }
  function onSession(s) {
    if (!s && oauthBusy) return; // wait for the Google code exchange before guarding
    var prevId = session && session.user ? session.user.id : null;
    session = s || null;
    var seq = ++mfaSeq;
    if (!session) { mfaCheckedKey = null; delete document.documentElement.dataset.mfa; }
    if (session && !isRecovery() && sessionKey(session) !== mfaCheckedKey) {
      // Deferred: calling auth methods synchronously inside onAuthStateChange can deadlock supabase-js.
      setTimeout(function () { resolveMfa(seq, session, prevId); }, 0);
      return;
    }
    finishSession(prevId);
  }

  async function logout(e) {
    var btn = e && e.currentTarget;
    setBusy(btn, true, "جارٍ الخروج…");
    try {
      var r = await sb.auth.signOut();
      if (r.error) throw new Error(r.error.message);
      clearRecovery();
      toast("تم تسجيل الخروج", true);
    } catch (err) {
      toast(arErr(err.message), false);
      setBusy(btn, false);
    }
  }

  function boot() {
    buildChrome();
    if (!window.supabase) {
      toast("تعذّر تحميل خدمة الاتصال، حدّث الصفحة أو تحقق من الإنترنت", false);
      markReady();
      return;
    }
    sb = window.supabase.createClient(SUPABASE_URL, SUPABASE_KEY, {
      auth: {
        detectSessionInUrl: false,
        persistSession: true,
        autoRefreshToken: true,
        flowType: "pkce",                 // Google sign-in uses PKCE; exchangeCodeForSession completes it
        storage: window.localStorage      // code_verifier lives in localStorage, not in third-party cookies
      }
    });
    startRecovery();
    sb.auth.onAuthStateChange(function (_ev, s) { onSession(s); });

    // Process the Google return whenever the URL carries a code or error. The session flag can be lost when the
    // OAuth round trip happens in a separate browser context (e.g. Android Custom Tabs), so it is not required here.
    var oqRet = new URLSearchParams(location.search);
    if (oauthPending() || oqRet.get("code") || oqRet.get("error") || oqRet.get("error_description")) {
      clearOauthFlag();
      var oq = new URLSearchParams(location.search);
      var oauthErr = oq.get("error_description") || oq.get("error");
      var oauthCode = oq.get("code");
      history.replaceState(null, "", location.pathname); // remove ?code / ?error from the address bar
      if (oauthCode) {
        oauthBusy = true;
        sb.auth.exchangeCodeForSession(oauthCode).then(function (r) {
          oauthBusy = false;
          if (r.error) throw new Error(r.error.message);
          toast("تم تسجيل الدخول بنجاح", true);
        }).catch(function (err) {
          oauthBusy = false;
          toast(arErr(err && err.message), false);
          onSession(null);
        });
      } else if (oauthErr) {
        toast(arErr(oauthErr), false);
      }
    }

    sb.auth.getSession().then(function (r) { onSession(r.data.session); })
      .catch(function (err) { reportError("SESSION_INIT", "getSession failed: " + (err && err.message), ""); toast(NET_MSG, false); onSession(null); });
    setTimeout(markReady, 6000); // never leave the page hidden
  }

  window.addEventListener("offline", function () { toast("لا يوجد اتصال بالإنترنت", false); });

  // Google sign-in (web). Flag is stored so the return is processed by boot() instead of the mobile deep-link handler.
  async function signInWithGoogle(e) {
    var btn = e && e.currentTarget;
    setBusy(btn, true, "جارٍ التحويل إلى Google…");
    try {
      try { sessionStorage.setItem(OAUTH_KEY, "1"); } catch (err) {}
      var r = await sb.auth.signInWithOAuth({
        provider: "google",
        options: { redirectTo: window.location.origin + "/index.html" }
      });
      if (r && r.error) throw new Error(r.error.message);
      // Browser navigates to Google; nothing else to do here.
    } catch (err) {
      clearOauthFlag();
      toast(arErr(err && err.message), false);
      setBusy(btn, false);
    }
  }

  // ---------- Shared: Android APK link + PWA install (auth.html and index.html) ----------
  var sharedStyle = document.createElement("style");
  sharedStyle.textContent =
    ".no-dl{display:flex;flex-wrap:wrap;gap:10px;justify-content:center;margin:14px 0}" +
    ".no-apk{display:inline-flex;align-items:center;justify-content:center;gap:8px;min-height:48px;padding:12px 20px;border-radius:999px;background:var(--gold-grad);color:var(--ink);font:inherit;font-weight:900;font-size:15px;text-decoration:none;flex:1 1 220px;box-shadow:0 8px 24px rgba(229,198,135,.18)}" +
    ".no-install{display:inline-flex;align-items:center;justify-content:center;min-height:48px;padding:12px 20px;border-radius:999px;border:1px solid var(--line-strong);background:transparent;color:var(--gold);font:inherit;font-weight:800;font-size:14px;cursor:pointer;flex:1 1 220px}" +
    ".no-steps{margin:12px 0 0;padding-inline-start:22px;display:grid;gap:10px;line-height:1.75;color:var(--text)}" +
    ".no-steps b{color:var(--gold)}";
  document.head.appendChild(sharedStyle);

  // App config (Android APK link) from get_public_app_config. Anonymous-callable, so it works on the sign-in page too.
  var appConfigP = null;
  function getAppConfig() {
    if (!appConfigP) {
      appConfigP = ready
        .then(function () { return sb ? rpc("get_public_app_config") : {}; })
        .then(function (c) { return c || {}; })
        .catch(function () { appConfigP = null; return {}; });
    }
    return appConfigP;
  }

  // A container is shown only when at least one of its buttons is visible.
  function syncDl() {
    $$(".no-dl").forEach(function (box) {
      box.hidden = !box.querySelector("[data-apk]:not([hidden]), [data-install]:not([hidden])");
    });
  }

  // Shows every [data-apk] link only when the DB holds a valid https URL. No link is shown otherwise.
  function applyApk() {
    var links = $$("[data-apk]");
    if (!links.length) return;
    getAppConfig().then(function (c) {
      var url = c && typeof c.apk_url === "string" ? c.apk_url : "";
      var ok = /^https:\/\/[^\s]+$/i.test(url);
      links.forEach(function (a) {
        if (ok) { a.href = url; a.hidden = false; }
        else { a.hidden = true; }
      });
      if (ok) {
        fetch("/version.json", { cache: "no-store" })
          .then(function (r) { return r.ok ? r.json() : null; })
          .then(function (v) {
            var ver = v && v.latestVersionName ? String(v.latestVersionName).replace(/-release$/i, "") : "";
            if (!ver) return;
            links.forEach(function (a) {
              var sp = a.querySelector("span");
              if (sp && !sp.dataset.verDone) {
                sp.textContent = sp.textContent + " (v" + ver + ")";
                sp.dataset.verDone = "1";
              }
            });
          }).catch(function () {});
      }
      syncDl();
    });
  }

  // PWA install. Android/Chromium: capture beforeinstallprompt. iPhone/iPad: Safari has no prompt, so show a visual guide.
  var deferredInstall = null;
  var IS_IOS = /iPhone|iPad|iPod/i.test(navigator.userAgent || "") ||
    (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
  var IS_STANDALONE = (window.matchMedia && window.matchMedia("(display-mode: standalone)").matches) ||
    window.navigator.standalone === true;

  window.addEventListener("beforeinstallprompt", function (e) {
    e.preventDefault();
    deferredInstall = e;
    syncInstall();
  });
  window.addEventListener("appinstalled", function () {
    deferredInstall = null;
    syncInstall();
  });

  function syncInstall() {
    var show = !IS_STANDALONE && (!!deferredInstall || IS_IOS);
    $$("[data-install]").forEach(function (b) { b.hidden = !show; });
    syncDl();
  }

  function openIosHelp() {
    var s = document.getElementById("noIosHelp");
    if (!s) {
      s = document.createElement("div");
      s.id = "noIosHelp";
      s.className = "sheet";
      s.setAttribute("role", "dialog");
      s.setAttribute("aria-modal", "true");
      s.setAttribute("aria-labelledby", "noIosTitle");
      s.hidden = true;
      s.innerHTML =
        '<div class="sheet-panel">' +
          '<div class="sheet-head"><h3 id="noIosTitle">إضافة Number One إلى الشاشة الرئيسية</h3>' +
          '<button type="button" class="sheet-close" aria-label="إغلاق">×</button></div>' +
          '<ol class="no-steps">' +
            '<li>افتح هذه الصفحة في <b>Safari</b>. التثبيت لا يعمل من متصفحات iPhone الأخرى.</li>' +
            '<li>اضغط زر <b>المشاركة</b> (المربع الذي يخرج منه سهم للأعلى) في أسفل الشاشة.</li>' +
            '<li>مرّر القائمة واختر <b>إضافة إلى الشاشة الرئيسية</b>.</li>' +
            '<li>اضغط <b>إضافة</b> في أعلى الشاشة، وستظهر الأيقونة مع تطبيقاتك.</li>' +
          '</ol>' +
        '</div>';
      s.addEventListener("click", function (e) {
        if (e.target === s || (e.target.closest && e.target.closest(".sheet-close"))) s.hidden = true;
      });
      document.body.appendChild(s);
    }
    s.hidden = false;
  }

  function onInstallClick() {
    if (deferredInstall) {
      var ev = deferredInstall;
      try {
        ev.prompt();
        ev.userChoice.then(function (c) {
          deferredInstall = null;
          syncInstall();
          if (c && c.outcome === "accepted") toast("تمت إضافة التطبيق إلى شاشتك الرئيسية", true);
        }).catch(function () { deferredInstall = null; syncInstall(); });
      } catch (err) {
        deferredInstall = null;
        syncInstall();
      }
      return;
    }
    openIosHelp();
  }

  document.addEventListener("click", function (e) {
    var b = e.target && e.target.closest ? e.target.closest("[data-install]") : null;
    if (b) onInstallClick();
  });

  // Offline indicator: tell the user when the connection drops so stale pages are not mistaken for live data.
  (function () {
    var bar = null;
    function show(isOnline) {
      if (!bar) {
        bar = document.createElement("div");
        bar.id = "offline-bar";
        bar.setAttribute("role", "status");
        bar.setAttribute("aria-live", "polite");
        document.body.appendChild(bar);
      }
      bar.textContent = isOnline ? "عادت الشبكة، جارٍ تحديث البيانات" : "لا يوجد اتصال بالإنترنت. البيانات المعروضة قد لا تكون محدّثة";
      bar.className = isOnline ? "online show" : "offline show";
      if (isOnline) setTimeout(function () { bar.className = "online"; }, 2500);
    }
    window.addEventListener("offline", function () { show(false); });
    window.addEventListener("online", function () { show(true); });
    if (navigator.onLine === false) window.addEventListener("DOMContentLoaded", function () { show(false); });
  })();

  // Service worker (sw.js already exists in the package but was never registered). Installability needs it.
  if ("serviceWorker" in navigator) {
    window.addEventListener("load", function () {
      navigator.serviceWorker.register("/sw.js").catch(function () {});
    });
  }

  // ---------- Public API for page scripts ----------
  window.NO = {
    SITE: SITE,
    ready: ready,
    sb: function () { return sb; },
    get session() { return session; },
    rpc: rpc,
    fn: fn,
    toast: toast,
    setBusy: setBusy,
    showAlert: showAlert,
    hideAlert: hideAlert,
    arErr: arErr,
    esc: esc,
    fmt: fmt,
    setPendingRef: setPendingRef,
    logout: logout,
    signInWithGoogle: signInWithGoogle,
    refreshBalance: refreshBalance,
    getAppConfig: getAppConfig,
    mfaNeeded: function () { return document.documentElement.dataset.mfa === "needed"; },
    isRecovery: isRecovery,
    recoveryError: recoveryError,
    recoveryDeepLink: recoveryDeepLink,
    clearRecovery: clearRecovery,
    reportError: reportError
  };

  syncInstall();
  applyApk();
  if (!handleCallback()) boot();
})();
