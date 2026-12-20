-- Phase 09.3: Voice Calling (Stream Audio Call) additive migration
-- Idempotent script safe to execute multiple times on PostgreSQL / Supabase.

CREATE TABLE IF NOT EXISTS public.voice_calls (
    id UUID PRIMARY KEY,
    booking_id UUID NOT NULL REFERENCES public.bookings(id) ON DELETE CASCADE,
    stream_call_type VARCHAR(32) NOT NULL DEFAULT 'audio_call',
    stream_call_id VARCHAR(128) NOT NULL UNIQUE,
    caller_id UUID NOT NULL REFERENCES public.users(id),
    callee_id UUID NOT NULL REFERENCES public.users(id),
    status VARCHAR(24) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    answered_at TIMESTAMPTZ NULL,
    ended_at TIMESTAMPTZ NULL,
    duration_seconds INTEGER NULL,
    ended_by_id UUID NULL REFERENCES public.users(id),
    end_reason VARCHAR(64) NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_voice_calls_status CHECK (
        status IN ('RINGING', 'ACTIVE', 'ENDED', 'REJECTED', 'MISSED', 'CANCELLED', 'FAILED')
    ),
    CONSTRAINT chk_voice_calls_duration_non_negative CHECK (
        duration_seconds IS NULL OR duration_seconds >= 0
    )
);

CREATE INDEX IF NOT EXISTS idx_voice_calls_booking_created
    ON public.voice_calls (booking_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_voice_calls_status_started
    ON public.voice_calls (status, started_at);

CREATE UNIQUE INDEX IF NOT EXISTS uq_voice_calls_booking_active
    ON public.voice_calls (booking_id)
    WHERE status IN ('RINGING', 'ACTIVE');

ALTER TABLE public.chat_messages
    ADD COLUMN IF NOT EXISTS call_id UUID NULL REFERENCES public.voice_calls(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_chat_messages_call_id
    ON public.chat_messages (call_id);
