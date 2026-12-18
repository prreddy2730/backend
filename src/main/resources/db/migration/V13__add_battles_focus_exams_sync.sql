-- V13: Quiz Battles, Smart Pomodoro Focus Sessions, Calendar Sync & Reminders, Mock Exams
ALTER TABLE students
    ADD COLUMN IF NOT EXISTS calendar_sync_token VARCHAR(128);

CREATE UNIQUE INDEX IF NOT EXISTS uq_students_calendar_sync_token
    ON students(calendar_sync_token)
    WHERE calendar_sync_token IS NOT NULL;

CREATE TABLE IF NOT EXISTS study_room_quiz_battles (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    room_id UUID NOT NULL REFERENCES study_rooms(id) ON DELETE CASCADE,
    started_by_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    started_by_name VARCHAR(120) NOT NULL,
    material_id UUID REFERENCES materials(id) ON DELETE SET NULL,
    topic VARCHAR(255) NOT NULL,
    questions_json TEXT NOT NULL,
    total_questions INTEGER NOT NULL DEFAULT 5,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_room_battles_room_created
    ON study_room_quiz_battles(room_id, created_at DESC);

CREATE TABLE IF NOT EXISTS study_room_quiz_scores (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    battle_id UUID NOT NULL REFERENCES study_room_quiz_battles(id) ON DELETE CASCADE,
    student_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    student_name VARCHAR(120) NOT NULL,
    score_percent INTEGER NOT NULL,
    correct_count INTEGER NOT NULL,
    total_questions INTEGER NOT NULL,
    time_taken_seconds INTEGER NOT NULL DEFAULT 0,
    answers_json TEXT,
    submitted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_room_battle_student UNIQUE (battle_id, student_id)
);

CREATE INDEX IF NOT EXISTS idx_room_battle_scores_rank
    ON study_room_quiz_scores(battle_id, score_percent DESC, time_taken_seconds ASC);

CREATE TABLE IF NOT EXISTS focus_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    student_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    subject_id UUID REFERENCES subjects(id) ON DELETE SET NULL,
    timetable_slot_id UUID REFERENCES timetable_slots(id) ON DELETE SET NULL,
    topic VARCHAR(255),
    mode VARCHAR(30) NOT NULL DEFAULT 'POMODORO',
    focus_minutes INTEGER NOT NULL DEFAULT 25,
    break_minutes INTEGER NOT NULL DEFAULT 5,
    completed_blocks INTEGER NOT NULL DEFAULT 1,
    distraction_count INTEGER NOT NULL DEFAULT 0,
    soundscape VARCHAR(40) NOT NULL DEFAULT 'off',
    completed BOOLEAN NOT NULL DEFAULT true,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ended_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_focus_sessions_student_started
    ON focus_sessions(student_id, started_at DESC);

CREATE TABLE IF NOT EXISTS study_reminders (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    student_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    title VARCHAR(255) NOT NULL,
    reminder_type VARCHAR(30) NOT NULL DEFAULT 'CUSTOM',
    remind_at TIMESTAMPTZ NOT NULL,
    lead_minutes INTEGER NOT NULL DEFAULT 30,
    is_enabled BOOLEAN NOT NULL DEFAULT true,
    notes TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_study_reminders_student
    ON study_reminders(student_id, remind_at ASC);

CREATE TABLE IF NOT EXISTS mock_exams (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    student_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    subject_id UUID REFERENCES subjects(id) ON DELETE SET NULL,
    exam_id UUID REFERENCES exams(id) ON DELETE SET NULL,
    title VARCHAR(255) NOT NULL,
    syllabus_topics TEXT,
    duration_minutes INTEGER NOT NULL DEFAULT 30,
    total_marks INTEGER NOT NULL DEFAULT 20,
    sections_json TEXT NOT NULL,
    questions_json TEXT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'READY',
    score_percent INTEGER,
    earned_marks INTEGER,
    weak_topics_json TEXT,
    diagnosis_summary TEXT,
    time_spent_seconds INTEGER,
    answers_json TEXT,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_mock_exams_student_created
    ON mock_exams(student_id, created_at DESC);
