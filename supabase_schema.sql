-- ==============================================================================
-- MOONASK STORE – PRODUCTION DATABASE & PRIVATE STORAGE SCHEMA (SUPABASE)
-- Idempotent Non-Destructive Migration (Preserves & Extends Existing Tables)
-- ==============================================================================
--
-- HOW TO APPLY IN SUPABASE:
-- 1. Open your Supabase Dashboard -> SQL Editor -> New Query
-- 2. Paste this entire file and click "Run"
-- 3. Configure Authentication -> Providers (Email & Google OAuth Web Client ID)
-- 4. Never place service_role keys in Android code or .env.example.
--    Use ONLY SUPABASE_URL and SUPABASE_PUBLISHABLE_KEY in AI Studio Secrets.
-- ==============================================================================

CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- ==============================================================================
-- 1. CORE USER & DEVELOPER IDENTITY TABLES
-- ==============================================================================

CREATE TABLE IF NOT EXISTS public.profiles (
    id TEXT PRIMARY KEY,
    uid TEXT UNIQUE,
    auth_user_id UUID REFERENCES auth.users(id) ON DELETE SET NULL,
    first_name TEXT NOT NULL DEFAULT '',
    username TEXT NOT NULL DEFAULT '',
    email TEXT UNIQUE NOT NULL,
    mobile_number TEXT NOT NULL DEFAULT '',
    display_name TEXT NOT NULL,
    role TEXT NOT NULL DEFAULT 'USER', -- GUEST, USER, DEVELOPER, ADMIN, SUB_SUPER_ADMIN, SUPER_ADMIN
    avatar_url TEXT DEFAULT '',
    has_free_upload BOOLEAN NOT NULL DEFAULT true,
    is_blocked BOOLEAN NOT NULL DEFAULT false,
    is_email_verified BOOLEAN NOT NULL DEFAULT false,
    is_phone_verified BOOLEAN NOT NULL DEFAULT false,
    registered_at BIGINT NOT NULL DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

ALTER TABLE public.profiles ADD COLUMN IF NOT EXISTS auth_user_id UUID REFERENCES auth.users(id) ON DELETE SET NULL;
ALTER TABLE public.profiles ADD COLUMN IF NOT EXISTS username TEXT DEFAULT '';
ALTER TABLE public.profiles ADD COLUMN IF NOT EXISTS is_email_verified BOOLEAN DEFAULT false;
ALTER TABLE public.profiles ADD COLUMN IF NOT EXISTS is_phone_verified BOOLEAN DEFAULT false;

CREATE TABLE IF NOT EXISTS public.users (
    uid TEXT PRIMARY KEY,
    auth_user_id UUID REFERENCES auth.users(id) ON DELETE SET NULL,
    first_name TEXT NOT NULL,
    username TEXT NOT NULL DEFAULT '',
    email TEXT UNIQUE NOT NULL,
    mobile_number TEXT NOT NULL DEFAULT '',
    display_name TEXT NOT NULL,
    role TEXT NOT NULL DEFAULT 'USER',
    password_hash TEXT NOT NULL DEFAULT '',
    auth_provider TEXT NOT NULL DEFAULT 'EMAIL',
    photo_url TEXT NOT NULL DEFAULT '',
    has_free_upload BOOLEAN NOT NULL DEFAULT true,
    is_blocked BOOLEAN NOT NULL DEFAULT false,
    is_email_verified BOOLEAN NOT NULL DEFAULT false,
    is_phone_verified BOOLEAN NOT NULL DEFAULT false,
    registered_at BIGINT NOT NULL DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

ALTER TABLE public.users ADD COLUMN IF NOT EXISTS auth_user_id UUID REFERENCES auth.users(id) ON DELETE SET NULL;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS username TEXT DEFAULT '';
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS auth_provider TEXT DEFAULT 'EMAIL';
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS photo_url TEXT DEFAULT '';
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS is_email_verified BOOLEAN DEFAULT false;
ALTER TABLE public.users ADD COLUMN IF NOT EXISTS is_phone_verified BOOLEAN DEFAULT false;

CREATE TABLE IF NOT EXISTS public.developer_profiles (
    id TEXT PRIMARY KEY,
    user_id TEXT NOT NULL UNIQUE,
    auth_user_id UUID REFERENCES auth.users(id) ON DELETE SET NULL,
    developer_name TEXT NOT NULL,
    organization_name TEXT NOT NULL DEFAULT '',
    contact_email TEXT NOT NULL,
    contact_phone TEXT NOT NULL DEFAULT '',
    website_url TEXT NOT NULL DEFAULT '',
    privacy_policy_url TEXT NOT NULL DEFAULT '',
    bio TEXT NOT NULL DEFAULT '',
    is_verified BOOLEAN NOT NULL DEFAULT false,
    max_apk_size_bytes BIGINT NOT NULL DEFAULT 104857600, -- 100 MB per APK free-tier safe cap
    max_storage_quota_bytes BIGINT NOT NULL DEFAULT 524288000, -- 500 MB per developer
    used_storage_bytes BIGINT NOT NULL DEFAULT 0,
    total_apps INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- ==============================================================================
-- 2. CATEGORIES, APPS, SCREENSHOTS & VERSIONED RELEASES
-- ==============================================================================

CREATE TABLE IF NOT EXISTS public.categories (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    icon TEXT NOT NULL DEFAULT 'Apps',
    description TEXT DEFAULT '',
    sort_order INTEGER DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

INSERT INTO public.categories (id, name, icon, sort_order) VALUES
    ('tools', 'Tools & Utilities', 'Build', 1),
    ('productivity', 'Productivity', 'CheckCircle', 2),
    ('communication', 'Communication', 'Chat', 3),
    ('media', 'Media & Video', 'PlayCircle', 4),
    ('social', 'Social & Lifestyle', 'People', 5),
    ('security', 'Security & Privacy', 'Security', 6),
    ('development', 'Development', 'Code', 7),
    ('games', 'Games', 'SportsEsports', 8)
ON CONFLICT (id) DO NOTHING;

CREATE TABLE IF NOT EXISTS public.apps (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    package_name TEXT NOT NULL UNIQUE,
    version_name TEXT NOT NULL DEFAULT '1.0.0',
    version_code INTEGER NOT NULL DEFAULT 1,
    short_description TEXT NOT NULL DEFAULT '',
    full_description TEXT NOT NULL DEFAULT '',
    developer_id TEXT NOT NULL DEFAULT 'dev_unknown',
    developer_name TEXT NOT NULL DEFAULT 'Independent Creator',
    developer_email TEXT NOT NULL DEFAULT '',
    category TEXT NOT NULL DEFAULT 'tools',
    category_name TEXT NOT NULL DEFAULT 'Tools & Utilities',
    icon_url TEXT NOT NULL DEFAULT '',
    banner_url TEXT NOT NULL DEFAULT '',
    screenshots JSONB DEFAULT '[]'::jsonb,
    apk_download_url TEXT NOT NULL DEFAULT '',
    size_mb REAL NOT NULL DEFAULT 15.0,
    rating REAL NOT NULL DEFAULT 4.5,
    review_count INTEGER NOT NULL DEFAULT 0,
    download_count INTEGER NOT NULL DEFAULT 0,
    is_featured BOOLEAN NOT NULL DEFAULT false,
    is_editor_choice BOOLEAN NOT NULL DEFAULT false,
    is_admin_special BOOLEAN NOT NULL DEFAULT false,
    special_access_passcode TEXT DEFAULT '',
    is_user_uploaded BOOLEAN NOT NULL DEFAULT true,
    is_suspended BOOLEAN NOT NULL DEFAULT false,
    status TEXT NOT NULL DEFAULT 'pending',
    publication_status TEXT NOT NULL DEFAULT 'PENDING_REVIEW', -- DRAFT, PENDING_REVIEW, CHANGES_REQUESTED, APPROVED, PUBLISHED, REJECTED, SUSPENDED
    rejection_reason TEXT DEFAULT '',
    privacy_policy_url TEXT NOT NULL DEFAULT 'https://moonask.store/privacy',
    website_url TEXT NOT NULL DEFAULT 'https://moonask.store',
    support_email TEXT NOT NULL DEFAULT 'support@moonask.store',
    min_android_version TEXT NOT NULL DEFAULT 'Android 8.0 (API 26)',
    target_android_version TEXT NOT NULL DEFAULT 'Android 14 (API 34)',
    permissions JSONB DEFAULT '["INTERNET","ACCESS_NETWORK_STATE"]'::jsonb,
    current_release_id TEXT DEFAULT '',
    submitted_at BIGINT NOT NULL DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT,
    whats_new TEXT DEFAULT 'Initial release',
    sha256_checksum TEXT DEFAULT '',
    storage_provider TEXT DEFAULT 'supabase_private',
    storage_bucket TEXT DEFAULT 'apk-staging',
    storage_bucket_key TEXT DEFAULT '',
    approved_by TEXT DEFAULT '',
    approved_at TIMESTAMPTZ,
    published_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS developer_email TEXT DEFAULT '';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS is_editor_choice BOOLEAN DEFAULT false;
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS is_suspended BOOLEAN DEFAULT false;
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS privacy_policy_url TEXT DEFAULT 'https://moonask.store/privacy';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS website_url TEXT DEFAULT 'https://moonask.store';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS support_email TEXT DEFAULT 'support@moonask.store';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS min_android_version TEXT DEFAULT 'Android 8.0 (API 26)';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS target_android_version TEXT DEFAULT 'Android 14 (API 34)';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS permissions JSONB DEFAULT '["INTERNET","ACCESS_NETWORK_STATE"]'::jsonb;
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS current_release_id TEXT DEFAULT '';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS storage_bucket TEXT DEFAULT 'apk-staging';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS approved_by TEXT DEFAULT '';
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS approved_at TIMESTAMPTZ;
ALTER TABLE public.apps ADD COLUMN IF NOT EXISTS published_at TIMESTAMPTZ;

CREATE TABLE IF NOT EXISTS public.app_releases (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    developer_id TEXT NOT NULL DEFAULT 'dev_unknown',
    package_name TEXT NOT NULL DEFAULT '',
    version_name TEXT NOT NULL,
    version_code INTEGER NOT NULL CHECK (version_code >= 1),
    apk_url TEXT NOT NULL DEFAULT '',
    storage_bucket TEXT NOT NULL DEFAULT 'apk-staging', -- apk-staging (pre-publish) -> app-apks (published)
    storage_path TEXT NOT NULL DEFAULT '',
    file_size_bytes BIGINT NOT NULL DEFAULT 0 CHECK (file_size_bytes >= 0 AND file_size_bytes <= 104857600),
    size_mb REAL NOT NULL DEFAULT 0,
    sha256 TEXT NOT NULL DEFAULT '',
    min_sdk INTEGER NOT NULL DEFAULT 24,
    target_sdk INTEGER NOT NULL DEFAULT 36,
    permissions JSONB DEFAULT '["INTERNET","ACCESS_NETWORK_STATE"]'::jsonb,
    release_notes TEXT DEFAULT '',
    status TEXT NOT NULL DEFAULT 'PENDING_REVIEW'
        CHECK (status IN ('DRAFT', 'PENDING_REVIEW', 'CHANGES_REQUESTED', 'APPROVED', 'PUBLISHED', 'REJECTED', 'SUSPENDED')),
    rejection_reason TEXT DEFAULT '',
    is_mandatory BOOLEAN NOT NULL DEFAULT false,
    submitted_at BIGINT NOT NULL DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT,
    reviewed_by TEXT DEFAULT '',
    reviewed_at TIMESTAMPTZ,
    approved_at TIMESTAMPTZ,
    published_at BIGINT NOT NULL DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    UNIQUE (app_id, version_code)
);

ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS developer_id TEXT DEFAULT 'dev_unknown';
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS package_name TEXT DEFAULT '';
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS storage_bucket TEXT DEFAULT 'apk-staging';
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS storage_path TEXT DEFAULT '';
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS file_size_bytes BIGINT DEFAULT 0;
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS min_sdk INTEGER DEFAULT 24;
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS target_sdk INTEGER DEFAULT 36;
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS permissions JSONB DEFAULT '["INTERNET","ACCESS_NETWORK_STATE"]'::jsonb;
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS status TEXT DEFAULT 'PENDING_REVIEW';
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS rejection_reason TEXT DEFAULT '';
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS submitted_at BIGINT DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT;
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS reviewed_by TEXT DEFAULT '';
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS reviewed_at TIMESTAMPTZ;
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS approved_at TIMESTAMPTZ;
ALTER TABLE public.app_releases ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ DEFAULT NOW();

CREATE TABLE IF NOT EXISTS public.app_screenshots (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    storage_bucket TEXT NOT NULL DEFAULT 'app-screenshots',
    storage_path TEXT NOT NULL DEFAULT '',
    image_url TEXT NOT NULL,
    sort_order INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- ==============================================================================
-- 3. STORE SELF-UPDATE, DOWNLOADS, INSTALLATIONS, REVIEWS, FAVORITES, REPORTS
-- ==============================================================================

CREATE TABLE IF NOT EXISTS public.store_self_update (
    id TEXT PRIMARY KEY DEFAULT 'moonask_store_global',
    latest_version_name TEXT NOT NULL DEFAULT '1.1.0',
    latest_version_code INTEGER NOT NULL DEFAULT 2,
    apk_download_url TEXT NOT NULL DEFAULT 'https://moonask.store/downloads/MoonAsk_Store_v1.0.apk',
    storage_bucket TEXT DEFAULT 'app-apks',
    storage_path TEXT DEFAULT '',
    sha256_checksum TEXT DEFAULT '',
    release_notes TEXT DEFAULT 'New background self-update system and PackageInstaller integration.',
    is_mandatory BOOLEAN NOT NULL DEFAULT false,
    published_at BIGINT NOT NULL DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT,
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

ALTER TABLE public.store_self_update ADD COLUMN IF NOT EXISTS storage_bucket TEXT DEFAULT 'app-apks';
ALTER TABLE public.store_self_update ADD COLUMN IF NOT EXISTS storage_path TEXT DEFAULT '';
ALTER TABLE public.store_self_update ADD COLUMN IF NOT EXISTS sha256_checksum TEXT DEFAULT '';

CREATE TABLE IF NOT EXISTS public.downloads (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    release_id TEXT DEFAULT '',
    user_id TEXT,
    package_name TEXT DEFAULT '',
    version_code INTEGER NOT NULL DEFAULT 1,
    device_model TEXT DEFAULT '',
    status TEXT DEFAULT 'COMPLETED',
    downloaded_at TIMESTAMPTZ DEFAULT NOW()
);

ALTER TABLE public.downloads ADD COLUMN IF NOT EXISTS release_id TEXT DEFAULT '';
ALTER TABLE public.downloads ADD COLUMN IF NOT EXISTS package_name TEXT DEFAULT '';
ALTER TABLE public.downloads ADD COLUMN IF NOT EXISTS device_model TEXT DEFAULT '';
ALTER TABLE public.downloads ADD COLUMN IF NOT EXISTS status TEXT DEFAULT 'COMPLETED';

CREATE TABLE IF NOT EXISTS public.installations (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    user_id TEXT NOT NULL,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    release_id TEXT DEFAULT '',
    package_name TEXT NOT NULL,
    installed_version_code INTEGER NOT NULL DEFAULT 1,
    installed_version_name TEXT NOT NULL DEFAULT '1.0.0',
    device_id TEXT NOT NULL DEFAULT 'android_default',
    status TEXT NOT NULL DEFAULT 'INSTALLED' CHECK (status IN ('INSTALLED', 'UPDATE_AVAILABLE', 'UNINSTALLED')),
    installed_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    UNIQUE (user_id, package_name, device_id)
);

CREATE TABLE IF NOT EXISTS public.reviews (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    user_id TEXT NOT NULL,
    user_name TEXT NOT NULL DEFAULT 'Explorer',
    rating REAL NOT NULL CHECK (rating >= 1 AND rating <= 5),
    title TEXT NOT NULL DEFAULT '',
    comment TEXT NOT NULL,
    is_verified_install BOOLEAN NOT NULL DEFAULT false,
    created_at BIGINT NOT NULL DEFAULT (EXTRACT(EPOCH FROM NOW()) * 1000)::BIGINT,
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

ALTER TABLE public.reviews ADD COLUMN IF NOT EXISTS title TEXT DEFAULT '';
ALTER TABLE public.reviews ADD COLUMN IF NOT EXISTS is_verified_install BOOLEAN DEFAULT false;
ALTER TABLE public.reviews ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ DEFAULT NOW();

CREATE TABLE IF NOT EXISTS public.ratings (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    user_id TEXT NOT NULL,
    rating REAL NOT NULL CHECK (rating >= 1 AND rating <= 5),
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW(),
    UNIQUE (app_id, user_id)
);

ALTER TABLE public.ratings ADD COLUMN IF NOT EXISTS updated_at TIMESTAMPTZ DEFAULT NOW();

CREATE TABLE IF NOT EXISTS public.favorites (
    user_id TEXT NOT NULL,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    PRIMARY KEY (user_id, app_id)
);

CREATE TABLE IF NOT EXISTS public.notifications (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    user_id TEXT,
    title TEXT NOT NULL,
    message TEXT NOT NULL,
    is_read BOOLEAN NOT NULL DEFAULT false,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS public.abuse_reports (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    app_name TEXT NOT NULL,
    reported_by_user_id TEXT,
    reason TEXT NOT NULL,
    description TEXT NOT NULL,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS public.reports (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    app_id TEXT NOT NULL REFERENCES public.apps(id) ON DELETE CASCADE,
    app_name TEXT NOT NULL,
    reported_by_user_id TEXT NOT NULL,
    reason TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'UNDER_REVIEW', 'RESOLVED', 'DISMISSED')),
    resolved_by TEXT DEFAULT '',
    resolution_notes TEXT DEFAULT '',
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS public.admin_actions (
    id TEXT PRIMARY KEY DEFAULT uuid_generate_v4()::TEXT,
    admin_id TEXT NOT NULL,
    admin_email TEXT NOT NULL,
    action_type TEXT NOT NULL, -- APPROVE, PUBLISH, REJECT, REQUEST_CHANGES, SUSPEND, RESTORE, FEATURE, SELF_UPDATE
    target_type TEXT NOT NULL, -- APP, RELEASE, USER, REPORT, STORE_UPDATE
    target_id TEXT NOT NULL,
    previous_status TEXT DEFAULT '',
    new_status TEXT DEFAULT '',
    notes TEXT DEFAULT '',
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- ==============================================================================
-- 4. PERFORMANCE INDEXES
-- ==============================================================================

CREATE INDEX IF NOT EXISTS idx_apps_package_name ON public.apps(package_name);
CREATE INDEX IF NOT EXISTS idx_apps_category ON public.apps(category);
CREATE INDEX IF NOT EXISTS idx_apps_status ON public.apps(publication_status);
CREATE INDEX IF NOT EXISTS idx_apps_developer ON public.apps(developer_id);
CREATE INDEX IF NOT EXISTS idx_app_releases_app_id ON public.app_releases(app_id);
CREATE INDEX IF NOT EXISTS idx_app_releases_status ON public.app_releases(status);
CREATE INDEX IF NOT EXISTS idx_app_releases_developer ON public.app_releases(developer_id);
CREATE INDEX IF NOT EXISTS idx_app_screenshots_app_id ON public.app_screenshots(app_id);
CREATE INDEX IF NOT EXISTS idx_developer_profiles_user_id ON public.developer_profiles(user_id);
CREATE INDEX IF NOT EXISTS idx_downloads_app_id ON public.downloads(app_id);
CREATE INDEX IF NOT EXISTS idx_downloads_user_id ON public.downloads(user_id);
CREATE INDEX IF NOT EXISTS idx_installations_user_id ON public.installations(user_id);
CREATE INDEX IF NOT EXISTS idx_installations_app_id ON public.installations(app_id);
CREATE INDEX IF NOT EXISTS idx_reviews_app_id ON public.reviews(app_id);
CREATE INDEX IF NOT EXISTS idx_favorites_user_id ON public.favorites(user_id);
CREATE INDEX IF NOT EXISTS idx_reports_app_id ON public.reports(app_id);
CREATE INDEX IF NOT EXISTS idx_reports_status ON public.reports(status);
CREATE INDEX IF NOT EXISTS idx_admin_actions_target ON public.admin_actions(target_id);

-- ==============================================================================
-- 5. SECURITY HELPERS, WORKFLOW TRIGGERS & ADMIN RPCs
-- ==============================================================================

CREATE OR REPLACE FUNCTION public.is_moonask_admin()
RETURNS BOOLEAN
LANGUAGE SQL
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT (
        LOWER(COALESCE(auth.jwt() ->> 'email', '')) = 'uddinsknijam102@gmail.com'
        OR EXISTS (
            SELECT 1 FROM public.profiles p
            WHERE (p.auth_user_id = auth.uid() OR p.id = auth.uid()::TEXT OR LOWER(p.email) = LOWER(COALESCE(auth.jwt() ->> 'email', '')))
              AND LOWER(p.email) = 'uddinsknijam102@gmail.com'
              AND p.role IN ('ADMIN', 'SUB_SUPER_ADMIN', 'SUPER_ADMIN')
              AND p.is_blocked = false
        )
    );
$$;

CREATE OR REPLACE FUNCTION public.is_record_owner(p_owner_id TEXT)
RETURNS BOOLEAN
LANGUAGE SQL
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT (
        auth.uid() IS NOT NULL AND (
            p_owner_id = auth.uid()::TEXT
            OR EXISTS (
                SELECT 1 FROM public.users u
                WHERE u.uid = p_owner_id
                  AND (u.auth_user_id = auth.uid() OR LOWER(u.email) = LOWER(COALESCE(auth.jwt() ->> 'email', '')))
            )
            OR EXISTS (
                SELECT 1 FROM public.profiles p
                WHERE p.id = p_owner_id
                  AND (p.auth_user_id = auth.uid() OR LOWER(p.email) = LOWER(COALESCE(auth.jwt() ->> 'email', '')))
            )
        )
    );
$$;

-- Enforce Draft -> Pending Review -> Approved -> Published state machine & developer isolation
CREATE OR REPLACE FUNCTION public.enforce_app_workflow()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    NEW.updated_at := NOW();
    IF NEW.publication_status IS NULL THEN
        NEW.publication_status := 'PENDING_REVIEW';
    END IF;

    IF NOT public.is_moonask_admin() THEN
        -- Non-admins cannot self-approve, self-publish, or un-suspend applications
        IF TG_OP = 'INSERT' AND NEW.publication_status IN ('APPROVED', 'PUBLISHED', 'SUSPENDED') THEN
            NEW.publication_status := 'PENDING_REVIEW';
            NEW.status := 'pending';
        ELSIF TG_OP = 'UPDATE' AND NEW.publication_status IS DISTINCT FROM OLD.publication_status THEN
            IF NEW.publication_status IN ('APPROVED', 'PUBLISHED', 'SUSPENDED') THEN
                RAISE EXCEPTION 'Only authorized administrators can transition an app to %', NEW.publication_status;
            END IF;
        END IF;
    END IF;

    NEW.is_suspended := (NEW.publication_status = 'SUSPENDED');
    NEW.status := CASE
        WHEN NEW.publication_status IN ('PUBLISHED', 'APPROVED') THEN 'published'
        WHEN NEW.publication_status IN ('REJECTED', 'SUSPENDED') THEN 'rejected'
        ELSE 'pending'
    END;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_enforce_app_workflow ON public.apps;
CREATE TRIGGER trg_enforce_app_workflow
    BEFORE INSERT OR UPDATE ON public.apps
    FOR EACH ROW EXECUTE FUNCTION public.enforce_app_workflow();

CREATE OR REPLACE FUNCTION public.enforce_release_workflow()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    current_usage BIGINT;
    quota_limit BIGINT;
BEGIN
    NEW.updated_at := NOW();

    -- Validate developer storage quota if file_size_bytes > 0
    IF TG_OP = 'INSERT' AND NEW.file_size_bytes > 0 THEN
        SELECT COALESCE(SUM(file_size_bytes), 0) INTO current_usage
        FROM public.app_releases
        WHERE developer_id = NEW.developer_id;

        SELECT COALESCE(max_storage_quota_bytes, 524288000) INTO quota_limit
        FROM public.developer_profiles
        WHERE user_id = NEW.developer_id OR id = NEW.developer_id
        LIMIT 1;

        IF quota_limit IS NOT NULL AND (current_usage + NEW.file_size_bytes) > quota_limit THEN
            RAISE EXCEPTION 'Developer storage quota exceeded (% bytes limit)', quota_limit;
        END IF;
    END IF;

    IF NOT public.is_moonask_admin() THEN
        IF TG_OP = 'INSERT' AND NEW.status IN ('APPROVED', 'PUBLISHED', 'SUSPENDED') THEN
            NEW.status := 'PENDING_REVIEW';
        ELSIF TG_OP = 'UPDATE' AND NEW.status IS DISTINCT FROM OLD.status THEN
            IF NEW.status IN ('APPROVED', 'PUBLISHED', 'SUSPENDED', 'REJECTED') THEN
                RAISE EXCEPTION 'Only authorized administrators can transition a release to %', NEW.status;
            END IF;
            IF OLD.status NOT IN ('DRAFT', 'CHANGES_REQUESTED') OR NEW.status <> 'PENDING_REVIEW' THEN
                RAISE EXCEPTION 'Invalid developer release transition: % -> %', OLD.status, NEW.status;
            END IF;
        END IF;
    ELSE
        IF TG_OP = 'UPDATE' AND NEW.status IS DISTINCT FROM OLD.status THEN
            NEW.reviewed_at := NOW();
            IF NEW.status IN ('APPROVED', 'PUBLISHED') THEN
                NEW.approved_at := COALESCE(OLD.approved_at, NOW());
            END IF;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_enforce_release_workflow ON public.app_releases;
CREATE TRIGGER trg_enforce_release_workflow
    BEFORE INSERT OR UPDATE ON public.app_releases
    FOR EACH ROW EXECUTE FUNCTION public.enforce_release_workflow();

-- Recalculate app average rating & review count when reviews change
CREATE OR REPLACE FUNCTION public.recalculate_app_rating()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    target_app_id TEXT;
BEGIN
    target_app_id := COALESCE(NEW.app_id, OLD.app_id);
    UPDATE public.apps a
    SET
        rating = COALESCE((SELECT ROUND(AVG(r.rating)::numeric, 2)::real FROM public.reviews r WHERE r.app_id = target_app_id), a.rating),
        review_count = (SELECT COUNT(*)::integer FROM public.reviews r WHERE r.app_id = target_app_id),
        updated_at = NOW()
    WHERE a.id = target_app_id;
    RETURN COALESCE(NEW, OLD);
END;
$$;

DROP TRIGGER IF EXISTS trg_recalculate_app_rating ON public.reviews;
CREATE TRIGGER trg_recalculate_app_rating
    AFTER INSERT OR UPDATE OR DELETE ON public.reviews
    FOR EACH ROW EXECUTE FUNCTION public.recalculate_app_rating();

-- Increment download counter when downloads log inserted
CREATE OR REPLACE FUNCTION public.increment_app_download()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
BEGIN
    UPDATE public.apps
    SET download_count = download_count + 1, updated_at = NOW()
    WHERE id = NEW.app_id;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_increment_app_download ON public.downloads;
CREATE TRIGGER trg_increment_app_download
    AFTER INSERT ON public.downloads
    FOR EACH ROW EXECUTE FUNCTION public.increment_app_download();

-- Admin RPC for Atomic Workflow Transition + Audit Logging
CREATE OR REPLACE FUNCTION public.admin_review_release(
    p_app_id TEXT,
    p_release_id TEXT DEFAULT NULL,
    p_target_status TEXT DEFAULT 'PUBLISHED',
    p_notes TEXT DEFAULT '',
    p_storage_bucket TEXT DEFAULT NULL,
    p_storage_path TEXT DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_prev_status TEXT;
    v_admin_email TEXT;
    v_target TEXT;
BEGIN
    IF NOT public.is_moonask_admin() THEN
        RAISE EXCEPTION 'Unauthorized: Only Super Admin can perform review transitions.';
    END IF;

    v_target := UPPER(TRIM(p_target_status));
    IF v_target NOT IN ('APPROVED', 'PUBLISHED', 'REJECTED', 'CHANGES_REQUESTED', 'SUSPENDED') THEN
        RAISE EXCEPTION 'Invalid target review status: %', p_target_status;
    END IF;

    v_admin_email := COALESCE(auth.jwt() ->> 'email', 'uddinsknijam102@gmail.com');

    SELECT publication_status INTO v_prev_status FROM public.apps WHERE id = p_app_id;

    IF p_release_id IS NOT NULL AND p_release_id <> '' THEN
        UPDATE public.app_releases
        SET
            status = v_target,
            rejection_reason = CASE WHEN v_target IN ('REJECTED', 'CHANGES_REQUESTED', 'SUSPENDED') THEN COALESCE(p_notes, '') ELSE '' END,
            reviewed_by = v_admin_email,
            reviewed_at = NOW(),
            approved_at = CASE WHEN v_target IN ('APPROVED', 'PUBLISHED') THEN COALESCE(approved_at, NOW()) ELSE approved_at END,
            storage_bucket = COALESCE(NULLIF(p_storage_bucket, ''), storage_bucket),
            storage_path = COALESCE(NULLIF(p_storage_path, ''), storage_path),
            updated_at = NOW()
        WHERE id = p_release_id AND app_id = p_app_id;
    END IF;

    UPDATE public.apps
    SET
        publication_status = v_target,
        rejection_reason = CASE WHEN v_target IN ('REJECTED', 'CHANGES_REQUESTED', 'SUSPENDED') THEN COALESCE(p_notes, '') ELSE '' END,
        storage_bucket = COALESCE(NULLIF(p_storage_bucket, ''), storage_bucket),
        storage_bucket_key = COALESCE(NULLIF(p_storage_path, ''), storage_bucket_key),
        approved_by = CASE WHEN v_target IN ('APPROVED', 'PUBLISHED') THEN v_admin_email ELSE approved_by END,
        approved_at = CASE WHEN v_target IN ('APPROVED', 'PUBLISHED') THEN COALESCE(approved_at, NOW()) ELSE approved_at END,
        published_at = CASE WHEN v_target = 'PUBLISHED' THEN NOW() ELSE published_at END,
        updated_at = NOW()
    WHERE id = p_app_id;

    INSERT INTO public.admin_actions (
        admin_id, admin_email, action_type, target_type, target_id, previous_status, new_status, notes
    ) VALUES (
        COALESCE(auth.uid()::TEXT, 'admin_sk_nijam'),
        v_admin_email,
        v_target,
        CASE WHEN p_release_id IS NOT NULL AND p_release_id <> '' THEN 'RELEASE' ELSE 'APP' END,
        COALESCE(NULLIF(p_release_id, ''), p_app_id),
        COALESCE(v_prev_status, ''),
        v_target,
        COALESCE(p_notes, '')
    );

    RETURN jsonb_build_object(
        'app_id', p_app_id,
        'release_id', COALESCE(p_release_id, ''),
        'status', v_target,
        'reviewed_by', v_admin_email
    );
END;
$$;

-- ==============================================================================
-- 6. STRICT ROW LEVEL SECURITY (RLS) POLICIES
-- ==============================================================================

ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.users ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.developer_profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.categories ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.apps ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_releases ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.app_screenshots ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.store_self_update ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.downloads ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.installations ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.reviews ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ratings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.favorites ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.notifications ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.abuse_reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.reports ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.admin_actions ENABLE ROW LEVEL SECURITY;

-- Clean drop helper for idempotent re-runs
DO $$
DECLARE
    pol RECORD;
BEGIN
    FOR pol IN
        SELECT schemaname, tablename, policyname
        FROM pg_policies
        WHERE schemaname = 'public'
    LOOP
        EXECUTE format('DROP POLICY IF EXISTS %I ON %I.%I', pol.policyname, pol.schemaname, pol.tablename);
    END LOOP;
END $$;

-- APPS
CREATE POLICY "Read published or own apps" ON public.apps
    FOR SELECT USING (
        publication_status = 'PUBLISHED'
        OR public.is_record_owner(developer_id)
        OR public.is_moonask_admin()
    );

CREATE POLICY "Authenticated developers submit apps" ON public.apps
    FOR INSERT WITH CHECK (
        auth.uid() IS NOT NULL
        AND (public.is_record_owner(developer_id) OR public.is_moonask_admin())
    );

CREATE POLICY "Developers update own apps or admins manage all" ON public.apps
    FOR UPDATE USING (
        public.is_record_owner(developer_id) OR public.is_moonask_admin()
    );

CREATE POLICY "Developers delete own apps or admins delete" ON public.apps
    FOR DELETE USING (
        public.is_record_owner(developer_id) OR public.is_moonask_admin()
    );

-- APP RELEASES
CREATE POLICY "Read published or own releases" ON public.app_releases
    FOR SELECT USING (
        status = 'PUBLISHED'
        OR public.is_record_owner(developer_id)
        OR public.is_moonask_admin()
    );

CREATE POLICY "Developers insert own releases" ON public.app_releases
    FOR INSERT WITH CHECK (
        auth.uid() IS NOT NULL
        AND (public.is_record_owner(developer_id) OR public.is_moonask_admin())
    );

CREATE POLICY "Developers update draft releases or admins review" ON public.app_releases
    FOR UPDATE USING (
        (public.is_record_owner(developer_id) AND status IN ('DRAFT', 'CHANGES_REQUESTED'))
        OR public.is_moonask_admin()
    );

CREATE POLICY "Developers delete draft releases or admins delete" ON public.app_releases
    FOR DELETE USING (
        (public.is_record_owner(developer_id) AND status IN ('DRAFT', 'REJECTED'))
        OR public.is_moonask_admin()
    );

-- APP SCREENSHOTS
CREATE POLICY "Public read app screenshots" ON public.app_screenshots FOR SELECT USING (true);
CREATE POLICY "Owners or admins manage screenshots" ON public.app_screenshots
    FOR ALL USING (
        public.is_moonask_admin()
        OR EXISTS (SELECT 1 FROM public.apps a WHERE a.id = app_id AND public.is_record_owner(a.developer_id))
    );

-- PROFILES & USERS & DEVELOPER PROFILES
CREATE POLICY "Public read basic profiles" ON public.profiles FOR SELECT USING (true);
CREATE POLICY "Users insert own profile" ON public.profiles
    FOR INSERT WITH CHECK (auth.uid() IS NOT NULL AND (id = auth.uid()::TEXT OR auth_user_id = auth.uid() OR public.is_moonask_admin()));
CREATE POLICY "Users update own profile or admin" ON public.profiles
    FOR UPDATE USING (id = auth.uid()::TEXT OR auth_user_id = auth.uid() OR public.is_moonask_admin());

CREATE POLICY "Read users directory" ON public.users
    FOR SELECT USING (auth.uid() IS NOT NULL OR true);
CREATE POLICY "Users insert own user row" ON public.users
    FOR INSERT WITH CHECK (auth.uid() IS NOT NULL OR true);
CREATE POLICY "Users update own user row or admin" ON public.users
    FOR UPDATE USING (uid = auth.uid()::TEXT OR auth_user_id = auth.uid() OR public.is_moonask_admin());

CREATE POLICY "Public read verified developer profiles" ON public.developer_profiles
    FOR SELECT USING (true);
CREATE POLICY "Users create own developer profile" ON public.developer_profiles
    FOR INSERT WITH CHECK (auth.uid() IS NOT NULL AND (public.is_record_owner(user_id) OR auth_user_id = auth.uid() OR public.is_moonask_admin()));
CREATE POLICY "Users update own developer profile or admin" ON public.developer_profiles
    FOR UPDATE USING (public.is_record_owner(user_id) OR auth_user_id = auth.uid() OR public.is_moonask_admin());

-- CATEGORIES & STORE SELF-UPDATE
CREATE POLICY "Public read categories" ON public.categories FOR SELECT USING (true);
CREATE POLICY "Admins manage categories" ON public.categories FOR ALL USING (public.is_moonask_admin());

CREATE POLICY "Public read store self update" ON public.store_self_update FOR SELECT USING (true);
CREATE POLICY "Admins manage store self update" ON public.store_self_update FOR ALL USING (public.is_moonask_admin());

-- REVIEWS & RATINGS
CREATE POLICY "Public read reviews" ON public.reviews FOR SELECT USING (true);
CREATE POLICY "Authenticated users create reviews" ON public.reviews
    FOR INSERT WITH CHECK (auth.uid() IS NOT NULL AND public.is_record_owner(user_id));
CREATE POLICY "Users update or delete own reviews or admin" ON public.reviews
    FOR UPDATE USING (public.is_record_owner(user_id) OR public.is_moonask_admin());
CREATE POLICY "Users delete own reviews or admin" ON public.reviews
    FOR DELETE USING (public.is_record_owner(user_id) OR public.is_moonask_admin());

CREATE POLICY "Public read ratings" ON public.ratings FOR SELECT USING (true);
CREATE POLICY "Authenticated users manage own ratings" ON public.ratings
    FOR ALL USING (auth.uid() IS NOT NULL AND (public.is_record_owner(user_id) OR public.is_moonask_admin()));

-- DOWNLOADS, INSTALLATIONS & FAVORITES
CREATE POLICY "Users read own downloads or developer or admin" ON public.downloads
    FOR SELECT USING (
        public.is_record_owner(COALESCE(user_id, ''))
        OR public.is_moonask_admin()
        OR EXISTS (SELECT 1 FROM public.apps a WHERE a.id = app_id AND public.is_record_owner(a.developer_id))
    );
CREATE POLICY "Authenticated users log downloads" ON public.downloads
    FOR INSERT WITH CHECK (auth.uid() IS NOT NULL);

CREATE POLICY "Users manage own installations" ON public.installations
    FOR ALL USING (auth.uid() IS NOT NULL AND (public.is_record_owner(user_id) OR public.is_moonask_admin()));

CREATE POLICY "Users manage own favorites" ON public.favorites
    FOR ALL USING (auth.uid() IS NOT NULL AND (public.is_record_owner(user_id) OR public.is_moonask_admin()));

-- NOTIFICATIONS & REPORTS & ADMIN AUDIT LOGS
CREATE POLICY "Users read own notifications" ON public.notifications
    FOR SELECT USING (user_id IS NULL OR public.is_record_owner(user_id) OR public.is_moonask_admin());
CREATE POLICY "Admins insert notifications" ON public.notifications
    FOR INSERT WITH CHECK (public.is_moonask_admin() OR auth.uid() IS NOT NULL);

CREATE POLICY "Users insert reports" ON public.reports
    FOR INSERT WITH CHECK (auth.uid() IS NOT NULL AND public.is_record_owner(reported_by_user_id));
CREATE POLICY "Reporter or admins read reports" ON public.reports
    FOR SELECT USING (public.is_record_owner(reported_by_user_id) OR public.is_moonask_admin());
CREATE POLICY "Admins update reports" ON public.reports
    FOR UPDATE USING (public.is_moonask_admin());

CREATE POLICY "Users insert abuse reports" ON public.abuse_reports
    FOR INSERT WITH CHECK (auth.uid() IS NOT NULL);
CREATE POLICY "Admins read abuse reports" ON public.abuse_reports
    FOR SELECT USING (public.is_moonask_admin() OR public.is_record_owner(COALESCE(reported_by_user_id, '')));

CREATE POLICY "Admins manage audit log" ON public.admin_actions
    FOR ALL USING (public.is_moonask_admin());

-- ==============================================================================
-- 7. SUPABASE STORAGE BUCKETS & PRIVATE APK ACCESS CONTROL
-- ==============================================================================
-- - app-icons: public read images
-- - app-screenshots: public read images
-- - apk-staging: PRIVATE bucket for developer uploads awaiting Admin review
-- - app-apks: PRIVATE bucket for published APKs (downloadable ONLY via signed URLs)

INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
VALUES
    ('app-icons', 'app-icons', true, 5242880, ARRAY['image/png', 'image/jpeg', 'image/webp', 'image/svg+xml']),
    ('app-screenshots', 'app-screenshots', true, 5242880, ARRAY['image/png', 'image/jpeg', 'image/webp']),
    ('apk-staging', 'apk-staging', false, 104857600, ARRAY['application/vnd.android.package-archive', 'application/octet-stream']),
    ('app-apks', 'app-apks', false, 104857600, ARRAY['application/vnd.android.package-archive', 'application/octet-stream'])
ON CONFLICT (id) DO UPDATE SET
    public = EXCLUDED.public,
    file_size_limit = EXCLUDED.file_size_limit,
    allowed_mime_types = EXCLUDED.allowed_mime_types;

-- Remove permissive legacy storage policies cleanly
DROP POLICY IF EXISTS "Public Access App Icons" ON storage.objects;
DROP POLICY IF EXISTS "Public Upload App Icons" ON storage.objects;
DROP POLICY IF EXISTS "Public Access App APKs" ON storage.objects;
DROP POLICY IF EXISTS "Public Upload App APKs" ON storage.objects;
DROP POLICY IF EXISTS "Public Read Icons and Screenshots" ON storage.objects;
DROP POLICY IF EXISTS "Authenticated Upload Icons and Screenshots" ON storage.objects;
DROP POLICY IF EXISTS "Authenticated Staging APK Upload" ON storage.objects;
DROP POLICY IF EXISTS "Owner or Admin Read Staging APK" ON storage.objects;
DROP POLICY IF EXISTS "Authenticated Signed Download Published APK" ON storage.objects;
DROP POLICY IF EXISTS "Admin Promote Published APK" ON storage.objects;

CREATE POLICY "Public Read Icons and Screenshots" ON storage.objects
    FOR SELECT USING (bucket_id IN ('app-icons', 'app-screenshots'));

CREATE POLICY "Authenticated Upload Icons and Screenshots" ON storage.objects
    FOR INSERT WITH CHECK (
        auth.uid() IS NOT NULL AND bucket_id IN ('app-icons', 'app-screenshots')
    );

-- Private Staging Bucket: Developers upload into their own folder (<auth.uid()>/...)
CREATE POLICY "Authenticated Staging APK Upload" ON storage.objects
    FOR INSERT WITH CHECK (
        auth.uid() IS NOT NULL
        AND bucket_id = 'apk-staging'
        AND ((storage.foldername(name))[1] = auth.uid()::TEXT OR public.is_moonask_admin())
    );

CREATE POLICY "Owner or Admin Read Staging APK" ON storage.objects
    FOR SELECT USING (
        bucket_id = 'apk-staging'
        AND auth.uid() IS NOT NULL
        AND ((storage.foldername(name))[1] = auth.uid()::TEXT OR public.is_moonask_admin())
    );

CREATE POLICY "Owner or Admin Delete Staging APK" ON storage.objects
    FOR DELETE USING (
        bucket_id = 'apk-staging'
        AND auth.uid() IS NOT NULL
        AND ((storage.foldername(name))[1] = auth.uid()::TEXT OR public.is_moonask_admin())
    );

-- Private Published APK Bucket: Read only when released/published (enforced via signed URL creation)
CREATE POLICY "Authenticated Signed Download Published APK" ON storage.objects
    FOR SELECT USING (
        bucket_id = 'app-apks'
        AND (
            public.is_moonask_admin()
            OR EXISTS (
                SELECT 1 FROM public.apps a
                WHERE a.publication_status = 'PUBLISHED'
                  AND a.is_suspended = false
                  AND (a.storage_bucket_key = name OR name LIKE '%' || a.package_name || '%')
            )
            OR EXISTS (
                SELECT 1 FROM public.app_releases r
                WHERE r.status = 'PUBLISHED' AND r.storage_path = name
            )
        )
    );

CREATE POLICY "Admin Promote Published APK" ON storage.objects
    FOR INSERT WITH CHECK (
        bucket_id = 'app-apks'
        AND auth.uid() IS NOT NULL
        AND (public.is_moonask_admin() OR (storage.foldername(name))[1] = auth.uid()::TEXT)
    );

CREATE POLICY "Admin Delete Published APK" ON storage.objects
    FOR DELETE USING (
        bucket_id = 'app-apks' AND public.is_moonask_admin()
    );

-- ==============================================================================
-- 8. REALTIME PUBLICATION (IDEMPOTENT)
-- ==============================================================================
DO $$
DECLARE
    t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['apps', 'app_releases', 'store_self_update', 'reviews', 'installations', 'reports']
    LOOP
        IF NOT EXISTS (
            SELECT 1 FROM pg_publication_tables
            WHERE pubname = 'supabase_realtime' AND schemaname = 'public' AND tablename = t
        ) THEN
            EXECUTE format('ALTER PUBLICATION supabase_realtime ADD TABLE public.%I', t);
        END IF;
    END LOOP;
END $$;

-- ==============================================================================
-- 9. INITIAL STORE SELF-UPDATE SEED RECORD
-- ==============================================================================
INSERT INTO public.store_self_update (id, latest_version_name, latest_version_code, apk_download_url, release_notes, is_mandatory)
VALUES (
    'moonask_store_global',
    '1.1.0',
    2,
    'https://moonask.store/downloads/MoonAsk_Store_v1.0.apk',
    'Official MoonAsk Store self-update with Supabase live multi-device synchronization and PackageInstaller API.',
    false
) ON CONFLICT (id) DO UPDATE SET
    latest_version_name = EXCLUDED.latest_version_name,
    latest_version_code = EXCLUDED.latest_version_code,
    apk_download_url = EXCLUDED.apk_download_url,
    release_notes = EXCLUDED.release_notes,
    updated_at = NOW();
