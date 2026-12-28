import { serve } from "https://deno.land/std@0.224.0/http/server.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

serve(async (req) => {
  try {
    const authHeader = req.headers.get("Authorization") ?? "";
    const url = Deno.env.get("SUPABASE_URL")!;
    const anonKey = Deno.env.get("SUPABASE_ANON_KEY")!;
    const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;

    const userClient = createClient(url, anonKey, {
      global: { headers: { Authorization: authHeader } },
    });
    const { data: { user }, error: authErr } = await userClient.auth.getUser();
    if (authErr || !user) return new Response("Unauthorized", { status: 401 });

    const adminClient = createClient(url, serviceKey);
    const { data: roleRow } = await adminClient
      .from("user_roles")
      .select("role")
      .eq("user_id", user.id)
      .maybeSingle();

    if (roleRow?.role !== "admin") return new Response("Forbidden", { status: 403 });

    const reqUrl = new URL(req.url);
    const email = (reqUrl.searchParams.get("email") ?? "").trim().toLowerCase();
    const callRef = (reqUrl.searchParams.get("call_ref") ?? "").trim();
    const format = (reqUrl.searchParams.get("format") ?? "html").trim().toLowerCase();
    let targetUserId = (reqUrl.searchParams.get("user_id") ?? "").trim();

    if (!targetUserId && email) {
      const { data: usersPage } = await adminClient.auth.admin.listUsers({ page: 1, perPage: 1000 });
      const matched = usersPage?.users?.find((u) => (u.email ?? "").toLowerCase() === email);
      if (matched) targetUserId = matched.id;
    }

    let query = adminClient
      .from("compliance_call_evidence")
      .select("*")
      .order("created_at", { ascending: false })
      .limit(200);

    if (targetUserId) query = query.eq("user_id", targetUserId);
    if (callRef) query = query.eq("call_ref", callRef);

    const { data: rows, error: dbErr } = await query;
    if (dbErr) return new Response(dbErr.message, { status: 500 });

    const escCsv = (v: unknown) => `"${String(v ?? "").replace(/"/g, '""')}"`;
    if (format === "csv") {
      const header = ["created_at", "user_id", "call_ref", "action", "destination_e164", "status", "ip_hash", "device_meta"].join(",");
      const body = (rows ?? []).map((r) =>
        [r.created_at, r.user_id, r.call_ref, r.action, r.destination_e164, r.status, r.ip_hash, JSON.stringify(r.device_meta ?? {})]
          .map(escCsv)
          .join(",")
      );
      return new Response([header, ...body].join("\n"), {
        status: 200,
        headers: {
          "Content-Type": "text/csv; charset=utf-8",
          "Content-Disposition": 'attachment; filename="compliance-report.csv"',
        },
      });
    }

    const escHtml = (v: unknown) =>
      String(v ?? "").replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");

    const htmlRows = (rows ?? []).map((r) => `
      <tr>
        <td>${escHtml(r.created_at)}</td>
        <td>${escHtml(r.call_ref)}</td>
        <td>${escHtml(r.action)}</td>
        <td>${escHtml(r.destination_e164)}</td>
        <td>${escHtml(r.status)}</td>
        <td><code>${escHtml(r.ip_hash)}</code></td>
        <td>${escHtml(JSON.stringify(r.device_meta ?? {}))}</td>
      </tr>`).join("");

    const html = `<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8" />
<title>تقرير التدقيق والامتثال</title>
<style>
  body{font-family:system-ui,sans-serif;margin:24px;color:#111}
  .bar{display:flex;gap:12px;justify-content:space-between;align-items:center;margin-bottom:16px}
  button{padding:8px 16px;cursor:pointer}
  table{width:100%;border-collapse:collapse;font-size:12px}
  th,td{border:1px solid #ccc;padding:6px 8px;text-align:right;word-break:break-word}
  th{background:#f3f4f6}
  @media print{.no-print{display:none}body{margin:0}}
</style></head><body>
  <div class="bar no-print">
    <div><strong>سجل التدقيق والامتثال القانوني</strong><div>المستخدم: ${escHtml(email || targetUserId || "الكل")} | العدد: ${(rows ?? []).length}</div></div>
    <button onclick="window.print()">طباعة / حفظ PDF</button>
  </div>
  <table><thead><tr>
    <th>الوقت (UTC)</th><th>مرجع المكالمة</th><th>الإجراء</th><th>الوجهة</th><th>الحالة</th><th>IP Hash</th><th>بيانات الجهاز</th>
  </tr></thead><tbody>${htmlRows || `<tr><td colspan="7">لا توجد سجلات مطابقة</td></tr>`}</tbody></table>
</body></html>`;

    return new Response(html, { status: 200, headers: { "Content-Type": "text/html; charset=utf-8" } });
  } catch (e) {
    return new Response(String(e), { status: 500 });
  }
});
