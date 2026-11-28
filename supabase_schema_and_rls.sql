-- ====================================================================
-- SUPABASE COMPLETE FIX FOR 403 FORBIDDEN & SYNC ERRORS
-- App: Mail Generator (Temporary Email Generator & Global Admin Panel)
-- Instructions: Copy ALL of this, paste in Supabase Dashboard -> SQL Editor -> Run
-- ====================================================================

-- 1. EXTENSIONS
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- 2. ENSURE TABLES EXIST
CREATE TABLE IF NOT EXISTS public.users (
    id TEXT PRIMARY KEY,
    device_token TEXT,
    username TEXT UNIQUE NOT NULL,
    is_admin BOOLEAN DEFAULT FALSE,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW())
);

CREATE TABLE IF NOT EXISTS public.inboxes (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    email_address TEXT UNIQUE NOT NULL,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW())
);

CREATE TABLE IF NOT EXISTS public.messages (
    id TEXT PRIMARY KEY,
    inbox_id TEXT NOT NULL,
    sender TEXT,
    subject TEXT,
    html_content TEXT,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW())
);

CREATE TABLE IF NOT EXISTS public.support_messages (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL,
    sender_username TEXT NOT NULL,
    message_text TEXT NOT NULL,
    reply_text TEXT,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW()),
    replied_at TIMESTAMPTZ,
    is_replied BOOLEAN DEFAULT FALSE
);

-- 3. INDEXES FOR FAST QUERIES & LOW EGRESS
CREATE INDEX IF NOT EXISTS idx_inboxes_user_id ON public.inboxes(user_id);
CREATE INDEX IF NOT EXISTS idx_inboxes_email_address ON public.inboxes(email_address);
CREATE INDEX IF NOT EXISTS idx_messages_inbox_id ON public.messages(inbox_id);
CREATE INDEX IF NOT EXISTS idx_messages_created_at ON public.messages(created_at DESC);
CREATE INDEX IF NOT EXISTS idx_support_user_id ON public.support_messages(user_id);

-- 4. GRANT FULL SCHEMA, TABLE, SEQUENCE & FUNCTION PERMISSIONS
-- (Fixes HTTP 403 "permission denied for table" in PostgREST)
GRANT USAGE ON SCHEMA public TO postgres, anon, authenticated, service_role;
GRANT ALL PRIVILEGES ON ALL TABLES IN SCHEMA public TO postgres, anon, authenticated, service_role;
GRANT ALL PRIVILEGES ON ALL SEQUENCES IN SCHEMA public TO postgres, anon, authenticated, service_role;
GRANT ALL PRIVILEGES ON ALL ROUTINES IN SCHEMA public TO postgres, anon, authenticated, service_role;

ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON TABLES TO postgres, anon, authenticated, service_role;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON SEQUENCES TO postgres, anon, authenticated, service_role;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT ALL ON ROUTINES TO postgres, anon, authenticated, service_role;

-- 5. DROP ALL EXISTING RLS POLICIES ON ALL 4 TABLES (REGARDLESS OF NAME)
DO $$
DECLARE
    pol RECORD;
BEGIN
    FOR pol IN
        SELECT policyname, tablename
        FROM pg_policies
        WHERE schemaname = 'public'
          AND tablename IN ('users', 'inboxes', 'messages', 'support_messages')
    LOOP
        EXECUTE format('DROP POLICY IF EXISTS %I ON public.%I', pol.policyname, pol.tablename);
    END LOOP;
END $$;

-- 6. ENABLE ROW LEVEL SECURITY & ADD UNIVERSAL APP POLICIES
-- Works with both anon key and authenticated JWT tokens so 403 never occurs
ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.inboxes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.support_messages ENABLE ROW LEVEL SECURITY;

CREATE POLICY "allow_all_users_access"
ON public.users
FOR ALL
TO anon, authenticated, service_role
USING (true)
WITH CHECK (true);

CREATE POLICY "allow_all_inboxes_access"
ON public.inboxes
FOR ALL
TO anon, authenticated, service_role
USING (true)
WITH CHECK (true);

CREATE POLICY "allow_all_messages_access"
ON public.messages
FOR ALL
TO anon, authenticated, service_role
USING (true)
WITH CHECK (true);

CREATE POLICY "allow_all_support_messages_access"
ON public.support_messages
FOR ALL
TO anon, authenticated, service_role
USING (true)
WITH CHECK (true);

-- 7. HELPER FUNCTION: is_admin()
CREATE OR REPLACE FUNCTION public.is_admin()
RETURNS BOOLEAN AS $$
BEGIN
  RETURN EXISTS (
    SELECT 1 FROM public.users
    WHERE id::text = auth.uid()::text AND is_admin = true
  );
END;
$$ LANGUAGE plpgsql SECURITY DEFINER STABLE SET search_path = public;

-- 8. AUTO-SYNC AUTH USER TO PUBLIC.USERS TRIGGER
CREATE OR REPLACE FUNCTION public.handle_new_user()
RETURNS TRIGGER AS $$
DECLARE
  v_username TEXT;
BEGIN
  v_username := COALESCE(
    NEW.raw_user_meta_data->>'username',
    SPLIT_PART(NEW.email, '@', 1)
  );

  IF EXISTS (SELECT 1 FROM public.users WHERE username = v_username AND id::text <> NEW.id::text) THEN
    v_username := v_username || '_' || SUBSTRING(NEW.id::text FROM 1 FOR 6);
  END IF;

  INSERT INTO public.users (id, device_token, username, is_admin, created_at)
  VALUES (
    NEW.id,
    NEW.email,
    v_username,
    FALSE,
    NOW()
  )
  ON CONFLICT (id) DO UPDATE
  SET device_token = EXCLUDED.device_token,
      username = COALESCE(public.users.username, EXCLUDED.username);

  RETURN NEW;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public;

DROP TRIGGER IF EXISTS on_auth_user_created ON auth.users;
CREATE TRIGGER on_auth_user_created
  AFTER INSERT ON auth.users
  FOR EACH ROW EXECUTE FUNCTION public.handle_new_user();

-- 9. RPC FUNCTION FOR INBOX TRANSFER
CREATE OR REPLACE FUNCTION public.transfer_mailbox_ownership(
  p_email_address TEXT,
  p_target_username TEXT,
  p_sender_id TEXT
)
RETURNS BOOLEAN AS $$
DECLARE
  v_target_id public.inboxes.user_id%TYPE;
  v_inbox_id public.inboxes.id%TYPE;
BEGIN
  SELECT id INTO v_target_id FROM public.users WHERE username = p_target_username LIMIT 1;
  IF v_target_id IS NULL THEN RETURN false; END IF;

  SELECT id INTO v_inbox_id FROM public.inboxes WHERE email_address = p_email_address LIMIT 1;
  IF v_inbox_id IS NULL THEN RETURN false; END IF;

  UPDATE public.inboxes SET user_id = v_target_id WHERE id = v_inbox_id;
  RETURN true;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public;

GRANT EXECUTE ON FUNCTION public.is_admin() TO anon, authenticated, service_role;
GRANT EXECUTE ON FUNCTION public.transfer_mailbox_ownership(TEXT, TEXT, TEXT) TO anon, authenticated, service_role;

-- Reload PostgREST schema cache immediately
NOTIFY pgrst, 'reload schema';
