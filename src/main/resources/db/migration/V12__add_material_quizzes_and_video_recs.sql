-- V12: Add material_quizzes table and recommended_videos on chat_history
CREATE TABLE IF NOT EXISTS material_quizzes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    material_id UUID NOT NULL REFERENCES materials(id) ON DELETE CASCADE,
    student_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    difficulty VARCHAR(20) NOT NULL DEFAULT 'MEDIUM',
    focus_topic VARCHAR(200),
    quiz_questions TEXT NOT NULL,
    total_questions INTEGER NOT NULL,
    last_score INTEGER,
    attempts_count INTEGER NOT NULL DEFAULT 0,
    last_selected_answers TEXT,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_material_quizzes_material_student
    ON material_quizzes(material_id, student_id, created_at DESC);

ALTER TABLE chat_history
    ADD COLUMN IF NOT EXISTS recommended_videos TEXT;
