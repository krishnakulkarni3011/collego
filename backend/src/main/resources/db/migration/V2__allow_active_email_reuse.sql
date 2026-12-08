-- Allow reusing an email address after the old account has been deactivated.
-- Keep the old inactive row for audit/history, but enforce uniqueness only
-- among active accounts.
DO $$
DECLARE
    constraint_name text;
BEGIN
    SELECT conname
      INTO constraint_name
      FROM pg_constraint
     WHERE conrelid = 'users'::regclass
       AND contype = 'u'
       AND (
           SELECT array_agg(a.attname::text ORDER BY k.ord)
             FROM unnest(conkey) WITH ORDINALITY AS k(attnum, ord)
             JOIN pg_attribute a
               ON a.attrelid = conrelid AND a.attnum = k.attnum
       ) = ARRAY['email']::text[];

    IF constraint_name IS NOT NULL THEN
        EXECUTE format('ALTER TABLE users DROP CONSTRAINT %I', constraint_name);
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS ux_users_email_active
    ON users (email)
    WHERE is_active = true;
