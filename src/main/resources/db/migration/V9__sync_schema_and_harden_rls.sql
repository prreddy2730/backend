-- ==========================================================
-- V9: Sync missing entity columns & harden Study Together RLS
-- ==========================================================
-- Fixes production startup failures under Hibernate ddl-auto=validate where
-- entity columns existed in schema-local.sql / JPA entities without Flyway
-- migrations, adds subject color/target_hours persistence, and replaces
-- overly permissive Study Together RLS policies from V3 with member-scoped
-- access checks.

-- 1. students: notification preference flags
ALTER TABLE students
    ADD COLUMN IF NOT EXISTS email_notifications BOOLEAN DEFAULT true,
    ADD COLUMN IF NOT EXISTS push_notifications BOOLEAN DEFAULT false;

-- 2. materials: title, material_type, created_at
ALTER TABLE materials
    ADD COLUMN IF NOT EXISTS title VARCHAR(200),
    ADD COLUMN IF NOT EXISTS material_type VARCHAR(50),
    ADD COLUMN IF NOT EXISTS created_at TIMESTAMPTZ DEFAULT now();

UPDATE materials
   SET created_at = COALESCE(created_at, upload_date, now())
 WHERE created_at IS NULL;

-- 3. subscriptions: optimistic locking version column
ALTER TABLE subscriptions
    ADD COLUMN IF NOT EXISTS version BIGINT DEFAULT 0;

UPDATE subscriptions
   SET version = 0
 WHERE version IS NULL;

-- 4. subjects: visual color & target study hours
ALTER TABLE subjects
    ADD COLUMN IF NOT EXISTS color VARCHAR(20),
    ADD COLUMN IF NOT EXISTS target_hours INTEGER;

-- 5. Harden Study Together RLS policies (replacing V3 permissive USING (true))
CREATE OR REPLACE FUNCTION is_study_room_member(p_room_id UUID)
RETURNS BOOLEAN
LANGUAGE sql
STABLE
SECURITY DEFINER
SET search_path = public
AS $$
    SELECT EXISTS (
        SELECT 1
          FROM study_rooms r
         WHERE r.id = p_room_id
           AND (
               r.owner_id = auth.uid()
               OR r.owner_id IN (
                   SELECT s.id FROM students s
                    WHERE s.firebase_uid = current_setting('request.jwt.claims', true)::json->>'sub'
                       OR s.firebase_uid = current_setting('request.jwt.claims', true)::json->>'user_id'
               )
           )
    )
    OR EXISTS (
        SELECT 1
          FROM study_room_participants p
         WHERE p.room_id = p_room_id
           AND (
               p.student_id = auth.uid()
               OR p.student_id IN (
                   SELECT s.id FROM students s
                    WHERE s.firebase_uid = current_setting('request.jwt.claims', true)::json->>'sub'
                       OR s.firebase_uid = current_setting('request.jwt.claims', true)::json->>'user_id'
               )
           )
    );
$$;

DROP POLICY IF EXISTS "Study room read access" ON study_rooms;
CREATE POLICY "Study room read access" ON study_rooms
    FOR SELECT
    USING (is_study_room_member(id));

DROP POLICY IF EXISTS "Study room participant access" ON study_room_participants;
CREATE POLICY "Study room participant access" ON study_room_participants
    FOR ALL
    USING (is_study_room_member(room_id));

DROP POLICY IF EXISTS "Study room messages access" ON study_room_messages;
CREATE POLICY "Study room messages access" ON study_room_messages
    FOR ALL
    USING (is_study_room_member(room_id));
