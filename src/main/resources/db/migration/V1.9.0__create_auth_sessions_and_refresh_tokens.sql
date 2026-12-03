CREATE TABLE public.auth_sessions (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES public.users(id) ON DELETE CASCADE,
    token_version integer NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    CHECK (expires_at > created_at AND expires_at <= created_at + interval '720 hours')
);

CREATE INDEX auth_sessions_active_by_user
    ON public.auth_sessions (user_id, token_version, expires_at) WHERE revoked_at IS NULL;
CREATE INDEX auth_sessions_by_user ON public.auth_sessions (user_id);
CREATE INDEX auth_sessions_by_expiry ON public.auth_sessions (expires_at);

CREATE TABLE public.auth_refresh_tokens (
    id uuid PRIMARY KEY,
    session_id uuid NOT NULL REFERENCES public.auth_sessions(id) ON DELETE CASCADE,
    token_hash varchar(64) NOT NULL UNIQUE,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz,
    replaced_by uuid,
    UNIQUE (session_id, id),
    FOREIGN KEY (session_id, replaced_by) REFERENCES public.auth_refresh_tokens(session_id, id),
    CHECK (expires_at >= created_at),
    CHECK (replaced_by IS NULL OR (revoked_at IS NOT NULL AND replaced_by <> id))
);

CREATE UNIQUE INDEX auth_refresh_tokens_one_active_per_session
    ON public.auth_refresh_tokens (session_id) WHERE revoked_at IS NULL;

ALTER TABLE public.auth_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.auth_refresh_tokens ENABLE ROW LEVEL SECURITY;

-- Account status can also be managed directly in Supabase.
CREATE FUNCTION public.revoke_sessions_on_account_lock() RETURNS trigger
LANGUAGE plpgsql
SET search_path = ''
AS $$
BEGIN
    NEW.token_version := greatest(coalesce(NEW.token_version, 0), coalesce(OLD.token_version, 0) + 1);
    UPDATE public.auth_sessions SET revoked_at = statement_timestamp()
    WHERE user_id = NEW.id AND revoked_at IS NULL;
    UPDATE public.auth_refresh_tokens t SET revoked_at = statement_timestamp()
    FROM public.auth_sessions s
    WHERE s.user_id = NEW.id AND t.session_id = s.id AND t.revoked_at IS NULL;
    RETURN NEW;
END;
$$;

CREATE TRIGGER revoke_sessions_on_account_lock
BEFORE UPDATE OF status ON public.users
FOR EACH ROW
WHEN (lower(NEW.status) = 'locked' AND lower(OLD.status) IS DISTINCT FROM 'locked')
EXECUTE FUNCTION public.revoke_sessions_on_account_lock();
