import { createClient } from "npm:@supabase/supabase-js@2";
// Called daily by pg_cron. Authentication: x-cron-secret, checked inside the database functions.
Deno.serve(async (req)=>{
  const secret = req.headers.get("x-cron-secret");
  if (req.method !== "POST" || !secret) return new Response("forbidden", {
    status: 403
  });
  const url = Deno.env.get("SUPABASE_URL") ?? "";
  const serviceKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
  if (!url || !serviceKey) return new Response("not_configured", {
    status: 503
  });
  const db = createClient(url, serviceKey, {
    auth: {
      persistSession: false,
      autoRefreshToken: false
    }
  });
  const { data, error } = await db.rpc("cleanup_receipt_candidates", {
    p_secret: secret
  });
  if (error) {
    console.error("candidates failed", error.message);
    return new Response("failed", {
      status: error.code === "42501" ? 403 : 500
    });
  }
  const paths = (data ?? []).map((r)=>r.path);
  if (paths.length === 0) return Response.json({
    deleted: 0
  });
  const removed = await db.storage.from("payment-receipts").remove(paths);
  if (removed.error) {
    console.error("remove failed", removed.error.message);
    return new Response("failed", {
      status: 500
    });
  }
  // Accept either an array of objects ({ name }) or plain strings, depending on the storage client version.
  const requested = new Set(paths);
  const deletedPaths = (Array.isArray(removed.data) ? removed.data : []).map((f)=>typeof f === "string" ? f : f?.name).filter((n)=>typeof n === "string" && requested.has(n));
  let marked = 0;
  if (deletedPaths.length > 0) {
    const { data: markData, error: markErr } = await db.rpc("mark_receipts_deleted", {
      p_secret: secret,
      p_paths: deletedPaths
    });
    if (markErr) {
      // Files are already gone; log and still report success so the cron run is not marked as failed.
      console.error("mark failed", markErr.message);
    } else {
      marked = typeof markData === "number" ? markData : 0;
    }
  }
  console.log(`deleted ${deletedPaths.length} receipt files, marked ${marked} rows`);
  return Response.json({
    deleted: deletedPaths.length,
    marked
  });
});
