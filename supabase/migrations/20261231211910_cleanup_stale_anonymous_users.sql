CREATE TABLE IF NOT EXISTS public.maintenance_job_logs (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_name         text NOT NULL,
  dry_run          boolean NOT NULL,
  started_at       timestamptz NOT NULL,
  finished_at      timestamptz NOT NULL,
  candidates_count int,
  protected_count  int,
  eligible_count   int,
  deleted_count    int,
  status           text NOT NULL,
  details          jsonb
);
ALTER TABLE public.maintenance_job_logs ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.maintenance_job_logs FROM anon, authenticated;

CREATE OR REPLACE FUNCTION public.cleanup_stale_anonymous_users(
  p_dry_run    boolean DEFAULT true,
  p_batch_size int     DEFAULT 500
)
RETURNS jsonb
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = ''
AS $$
DECLARE
  v_started    timestamptz := clock_timestamp();
  v_candidates text[] := '{}';
  v_protected  text[] := '{}';
  v_safe       text[] := '{}';
  v_tmp        text[];
  v_rec        record;
  v_deleted    int := 0;
  v_result     jsonb;
BEGIN
  -- 1) المرشحون: مجهول + أقدم من 48 ساعة + آخر دخول قديم أو غير موجود
  SELECT coalesce(array_agg(x.id::text), '{}')
    INTO v_candidates
    FROM (
      SELECT u.id
        FROM auth.users u
       WHERE u.is_anonymous = true
         AND u.created_at < now() - interval '48 hours'
         AND (u.last_sign_in_at IS NULL OR u.last_sign_in_at < now() - interval '48 hours')
       ORDER BY u.created_at
       LIMIT p_batch_size
    ) x;

  -- 2) أي صف مرتبط بالمستخدم في أي جدول عام = محمي
  IF cardinality(v_candidates) > 0 THEN
    FOR v_rec IN
      SELECT c.table_name, c.column_name
        FROM information_schema.columns c
       WHERE c.table_schema = 'public'
         AND c.column_name IN ('user_id','referrer_user_id','referred_user_id',
                               'referral_user_id','target_user_id')
         AND c.data_type IN ('uuid','text','character varying')
    LOOP
      EXECUTE format(
        'SELECT coalesce(array_agg(DISTINCT t.%1$I::text), ''{}'')
           FROM public.%2$I t
          WHERE t.%1$I::text = ANY($1)',
        v_rec.column_name, v_rec.table_name)
        INTO v_tmp USING v_candidates;
      v_protected := v_protected || coalesce(v_tmp, '{}');
    END LOOP;

    -- منع التكرار في قائمة المحميين
    SELECT coalesce(array_agg(DISTINCT p), '{}')
      INTO v_protected
      FROM unnest(v_protected) AS p
     WHERE p IS NOT NULL;
  END IF;

  -- 3) المؤهلون للحذف = المرشحون ناقص المحميين
  SELECT coalesce(array_agg(c), '{}')
    INTO v_safe
    FROM unnest(v_candidates) AS c
   WHERE NOT (c = ANY(v_protected));

  -- 4) الحذف الفعلي (يُتخطى في وضع الفحص)
  IF NOT p_dry_run AND cardinality(v_safe) > 0 THEN
    DELETE FROM auth.users u
     WHERE u.id::text = ANY(v_safe)
       AND u.is_anonymous = true
       AND u.created_at < now() - interval '48 hours';
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
  END IF;

  v_result := jsonb_build_object(
    'dry_run',    p_dry_run,
    'candidates', cardinality(v_candidates),
    'protected',  cardinality(v_protected),
    'eligible',   cardinality(v_safe),
    'deleted',    v_deleted
  );

  INSERT INTO public.maintenance_job_logs
    (job_name, dry_run, started_at, finished_at, candidates_count,
     protected_count, eligible_count, deleted_count, status, details)
  VALUES
    ('cleanup_stale_anonymous_users', p_dry_run, v_started, clock_timestamp(),
     cardinality(v_candidates), cardinality(v_protected), cardinality(v_safe),
     v_deleted, 'ok', v_result);

  RETURN v_result;

EXCEPTION WHEN OTHERS THEN
  INSERT INTO public.maintenance_job_logs
    (job_name, dry_run, started_at, finished_at, status, details)
  VALUES
    ('cleanup_stale_anonymous_users', p_dry_run, v_started, clock_timestamp(),
     'error', jsonb_build_object('sqlstate', SQLSTATE, 'message', SQLERRM));
  RETURN jsonb_build_object('status', 'error', 'message', SQLERRM);
END;
$$;

REVOKE ALL ON FUNCTION public.cleanup_stale_anonymous_users(boolean, int)
  FROM PUBLIC, anon, authenticated;

SELECT cron.schedule(
  'cleanup-anonymous-users',
  '0 3 * * *',
  $$SELECT public.cleanup_stale_anonymous_users(false, 500);$$
);
