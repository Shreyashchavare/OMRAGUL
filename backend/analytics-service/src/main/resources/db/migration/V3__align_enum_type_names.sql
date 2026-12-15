-- ============================================================================
-- OMRAGUL Analytics Service — Database Schema Migration
-- Migration Version: V3
-- Purpose: Align PostgreSQL enum type names with Hibernate 6/7 SqlTypes.NAMED_ENUM
--          default resolution (Java simple class names in lowercase).
-- ============================================================================

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_type WHERE typname = 'event_type') THEN
        ALTER TYPE event_type RENAME TO eventtype;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_type WHERE typname = 'event_status') THEN
        ALTER TYPE event_status RENAME TO eventstatus;
    END IF;
    IF EXISTS (SELECT 1 FROM pg_type WHERE typname = 'source_service') THEN
        ALTER TYPE source_service RENAME TO sourceservice;
    END IF;
END $$;
