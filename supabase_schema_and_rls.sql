-- ====================================================================
-- SUPABASE COMPLETE DATABASE SCHEMA & ROW LEVEL SECURITY (RLS) POLICIES
-- App: Mail Generator (Temporary Email Generator & Global Admin Panel)
-- Instructions: Run this in Supabase Dashboard -> SQL Editor -> New Query -> Run
-- ====================================================================

-- 1. EXTENSIONS
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- 2. USERS TABLE (Public Profile)
CREATE TABLE IF NOT EXISTS public.users (
    id UUID PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    device_token TEXT,
    username TEXT UNIQUE NOT NULL,
    is_admin BOOLEAN DEFAULT FALSE,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW())
);

-- 3. INBOXES TABLE
CREATE TABLE IF NOT EXISTS public.inboxes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    email_address TEXT UNIQUE NOT NULL,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW())
);

-- 4. MESSAGES TABLE
CREATE TABLE IF NOT EXISTS public.messages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    inbox_id UUID NOT NULL REFERENCES public.inboxes(id) ON DELETE CASCADE,
    sender TEXT,
    subject TEXT,
    html_content TEXT,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW())
);

-- 5. SUPPORT MESSAGES TABLE
CREATE TABLE IF NOT EXISTS public.support_messages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    sender_username TEXT NOT NULL,
    message_text TEXT NOT NULL,
    reply_text TEXT,
    created_at TIMESTAMPTZ DEFAULT TIMEZONE('utc'::text, NOW()),
    replied_at TIMESTAMPTZ,
    is_replied BOOLEAN DEFAULT FALSE
);

-- 6. INDEXES FOR PERFORMANCE & FAST FILTERING
CREATE INDEX IF NOT EXISTS idx_inboxes_user_id ON public.inboxes(user_id);
CREATE INDEX IF NOT EXISTS idx_inboxes_email_address ON public.inboxes(email_address);
CREATE INDEX IF NOT EXISTS idx_messages_inbox_id ON public.messages(inbox_id);
CREATE INDEX IF NOT EXISTS idx_messages_created_at ON public.messages(created_at DESC);
CREATE INDEX IF NOT EXISTS idx_support_user_id ON public.support_messages(user_id);

-- 7. SECURITY DEFINER HELPER: is_admin()
-- Checks if current authenticated user has is_admin = true.
-- SECURITY DEFINER prevents infinite recursion in RLS policies.
-- Uses ::text casts so it works whether id columns are UUID or TEXT.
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
-- Automatically creates a public.users row whenever a user signs up via Supabase Auth
CREATE OR REPLACE FUNCTION public.handle_new_user()
RETURNS TRIGGER AS $$
DECLARE
  v_username TEXT;
BEGIN
  v_username := COALESCE(
    NEW.raw_user_meta_data->>'username',
    SPLIT_PART(NEW.email, '@', 1)
  );

  -- Ensure username uniqueness if clash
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

-- Backfill any existing auth users who don't have a public.users row yet
INSERT INTO public.users (id, device_token, username, is_admin, created_at)
SELECT 
  u.id, 
  u.email, 
  COALESCE(u.raw_user_meta_data->>'username', SPLIT_PART(u.email, '@', 1)), 
  FALSE, 
  u.created_at
FROM auth.users u
WHERE NOT EXISTS (
  SELECT 1 FROM public.users pu WHERE pu.id::text = u.id::text
)
ON CONFLICT DO NOTHING;

-- 9. ENABLE ROW LEVEL SECURITY (RLS) ON ALL TABLES
ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.inboxes ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.messages ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.support_messages ENABLE ROW LEVEL SECURITY;

-- 10. DROP OLD POLICIES TO AVOID CONFLICTS
DROP POLICY IF EXISTS "Users and anon can view profiles" ON public.users;
DROP POLICY IF EXISTS "Users can read profiles" ON public.users;
DROP POLICY IF EXISTS "Users can insert own profile" ON public.users;
DROP POLICY IF EXISTS "Users can update own profile" ON public.users;
DROP POLICY IF EXISTS "Admins can delete user" ON public.users;
DROP POLICY IF EXISTS "Admins have full access to users" ON public.users;

DROP POLICY IF EXISTS "Users and admins can select inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Users can select own inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Users and admins can insert inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Users can insert own inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Users and admins can update inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Users can update own inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Users and admins can delete inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Users can delete own inboxes" ON public.inboxes;
DROP POLICY IF EXISTS "Admins have full access to inboxes" ON public.inboxes;

DROP POLICY IF EXISTS "Users view messages of their inboxes" ON public.messages;
DROP POLICY IF EXISTS "Users can view messages of their inboxes" ON public.messages;
DROP POLICY IF EXISTS "Allow inserting messages for valid inboxes" ON public.messages;
DROP POLICY IF EXISTS "Anyone can insert messages" ON public.messages;
DROP POLICY IF EXISTS "Users and admins can delete messages" ON public.messages;
DROP POLICY IF EXISTS "Users can delete messages of their inboxes" ON public.messages;
DROP POLICY IF EXISTS "Admins have full access to messages" ON public.messages;

DROP POLICY IF EXISTS "Users and admins view support tickets" ON public.support_messages;
DROP POLICY IF EXISTS "Users can view own support messages" ON public.support_messages;
DROP POLICY IF EXISTS "Users create support tickets" ON public.support_messages;
DROP POLICY IF EXISTS "Users can insert support messages" ON public.support_messages;
DROP POLICY IF EXISTS "Admins update support tickets" ON public.support_messages;
DROP POLICY IF EXISTS "Users and admins delete support tickets" ON public.support_messages;
DROP POLICY IF EXISTS "Admins have full access to support messages" ON public.support_messages;

-- 11. POLICIES FOR USERS TABLE
-- Anyone (anon & authenticated) can search/view profiles (required for username uniqueness check & admin)
CREATE POLICY "Users and anon can view profiles"
ON public.users FOR SELECT
USING (true);

-- User can insert their own profile; Admin can insert any
CREATE POLICY "Users can insert own profile"
ON public.users FOR INSERT
WITH CHECK (auth.uid()::text = id::text OR public.is_admin());

-- User can update their own profile; Admin can update any
CREATE POLICY "Users can update own profile"
ON public.users FOR UPDATE
USING (auth.uid()::text = id::text OR public.is_admin())
WITH CHECK (auth.uid()::text = id::text OR public.is_admin());

-- Admin can delete users
CREATE POLICY "Admins can delete user"
ON public.users FOR DELETE
USING (public.is_admin());

-- 12. POLICIES FOR INBOXES TABLE
-- Users view own inboxes; Admins view all
CREATE POLICY "Users and admins can select inboxes"
ON public.inboxes FOR SELECT
USING (auth.uid()::text = user_id::text OR public.is_admin());

-- Users insert own inboxes; Admins insert any
CREATE POLICY "Users and admins can insert inboxes"
ON public.inboxes FOR INSERT
WITH CHECK (auth.uid()::text = user_id::text OR public.is_admin());

-- Users update own inboxes (e.g. transfer ownership); Admins update any
CREATE POLICY "Users and admins can update inboxes"
ON public.inboxes FOR UPDATE
USING (auth.uid()::text = user_id::text OR public.is_admin())
WITH CHECK (auth.uid()::text = user_id::text OR public.is_admin());

-- Users delete own inboxes; Admins delete any
CREATE POLICY "Users and admins can delete inboxes"
ON public.inboxes FOR DELETE
USING (auth.uid()::text = user_id::text OR public.is_admin());

-- 13. POLICIES FOR MESSAGES TABLE
-- Users view messages for inboxes they own; Admins view all
CREATE POLICY "Users view messages of their inboxes"
ON public.messages FOR SELECT
USING (
  EXISTS (
    SELECT 1 FROM public.inboxes 
    WHERE inboxes.id::text = messages.inbox_id::text 
      AND (inboxes.user_id::text = auth.uid()::text OR public.is_admin())
  )
);

-- Allow inserting incoming emails (both authenticated users, webhooks, and anon with valid inbox)
CREATE POLICY "Allow inserting messages for valid inboxes"
ON public.messages FOR INSERT
WITH CHECK (
  EXISTS (
    SELECT 1 FROM public.inboxes 
    WHERE inboxes.id::text = messages.inbox_id::text
  ) OR public.is_admin()
);

-- Users delete messages in their inboxes; Admins delete any
CREATE POLICY "Users and admins can delete messages"
ON public.messages FOR DELETE
USING (
  EXISTS (
    SELECT 1 FROM public.inboxes 
    WHERE inboxes.id::text = messages.inbox_id::text 
      AND (inboxes.user_id::text = auth.uid()::text OR public.is_admin())
  )
);

-- 14. POLICIES FOR SUPPORT MESSAGES TABLE
-- Users view own tickets; Admins view all
CREATE POLICY "Users and admins view support tickets"
ON public.support_messages FOR SELECT
USING (auth.uid()::text = user_id::text OR public.is_admin());

-- Users insert own tickets
CREATE POLICY "Users create support tickets"
ON public.support_messages FOR INSERT
WITH CHECK (auth.uid()::text = user_id::text OR public.is_admin());

-- Admins reply to tickets
CREATE POLICY "Admins update support tickets"
ON public.support_messages FOR UPDATE
USING (public.is_admin())
WITH CHECK (public.is_admin());

-- Users delete own tickets; Admins delete any
CREATE POLICY "Users and admins delete support tickets"
ON public.support_messages FOR DELETE
USING (auth.uid()::text = user_id::text OR public.is_admin());

-- 15. RPC FUNCTION FOR SECURE INBOX TRANSFER
CREATE OR REPLACE FUNCTION public.transfer_mailbox_ownership(
  p_email_address TEXT,
  p_target_username TEXT,
  p_sender_id TEXT
)
RETURNS BOOLEAN AS $$
DECLARE
  v_target_id public.inboxes.user_id%TYPE;
  v_inbox_id public.inboxes.id%TYPE;
  v_current_owner public.inboxes.user_id%TYPE;
BEGIN
  SELECT id INTO v_target_id FROM public.users WHERE username = p_target_username LIMIT 1;
  IF v_target_id IS NULL THEN RETURN false; END IF;

  SELECT id, user_id INTO v_inbox_id, v_current_owner FROM public.inboxes WHERE email_address = p_email_address LIMIT 1;
  IF v_inbox_id IS NULL THEN RETURN false; END IF;

  -- Verify sender owns the inbox or is admin
  IF (auth.uid() IS NULL OR v_current_owner::text IS DISTINCT FROM auth.uid()::text) AND NOT public.is_admin() THEN
    RETURN false;
  END IF;

  UPDATE public.inboxes SET user_id = v_target_id WHERE id = v_inbox_id;
  RETURN true;
END;
$$ LANGUAGE plpgsql SECURITY DEFINER SET search_path = public;
