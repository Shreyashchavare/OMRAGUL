-- ============================================================================
-- OMRAGUL Analytics Service — Database Schema Migration
-- Database: PostgreSQL / analytics_db
-- Migration Version: V2
-- Purpose: Add composite index for user-level analytics queries by actor_id and occurred_at
-- ============================================================================

CREATE INDEX IF NOT EXISTS idx_analytics_events_actor_occurred
    ON analytics_events (actor_id, occurred_at DESC)
    WHERE actor_id IS NOT NULL;
