-- ============================================================
-- schema-local.sql  (H2 in-memory, PostgreSQL compatibility mode)
-- Mirrors V1 + V2 + V3 Flyway migrations for local development
-- H2 quirk: UUID column must be declared as:
--   id UUID DEFAULT RANDOM_UUID() NOT NULL, PRIMARY KEY (id)
-- ============================================================

-- 1. students
CREATE TABLE IF NOT EXISTS students (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    firebase_uid VARCHAR(128) NOT NULL,
    phone_number VARCHAR(20),
    full_name VARCHAR(100),
    email VARCHAR(150),
    college_name VARCHAR(200),
    semester INTEGER,
    department VARCHAR(100),
    available_hours_per_day DECIMAL(4,1) DEFAULT 4.0,
    preferred_study_time VARCHAR(20) DEFAULT 'EVENING',
    is_premium BOOLEAN DEFAULT false,
    email_notifications BOOLEAN DEFAULT true,
    push_notifications BOOLEAN DEFAULT false,
    study_streak INTEGER DEFAULT 0,
    last_active_date DATE,
    profile_picture_url TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uq_students_firebase_uid UNIQUE (firebase_uid),
    CONSTRAINT uq_students_phone UNIQUE (phone_number)
);

-- 2. subjects
CREATE TABLE IF NOT EXISTS subjects (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID,
    subject_name VARCHAR(100) NOT NULL,
    subject_code VARCHAR(20),
    credits INTEGER,
    difficulty_level INTEGER DEFAULT 3 CHECK (difficulty_level >= 1 AND difficulty_level <= 5),
    semester INTEGER,
    color VARCHAR(20),
    target_hours INTEGER,
    syllabus TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

ALTER TABLE subjects ADD COLUMN IF NOT EXISTS syllabus TEXT;

-- 3. marks
CREATE TABLE IF NOT EXISTS marks (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID,
    subject_id UUID,
    exam_type VARCHAR(50),
    marks_obtained DECIMAL(6,2),
    total_marks DECIMAL(6,2),
    percentage DECIMAL(5,2),
    exam_date DATE,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE CASCADE
);

-- 4. exams
CREATE TABLE IF NOT EXISTS exams (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID,
    subject_id UUID,
    exam_name VARCHAR(100),
    exam_date DATE NOT NULL,
    exam_type VARCHAR(50),
    duration_hours DECIMAL(4,1),
    syllabus_covered TEXT,
    difficulty VARCHAR(20),
    notes TEXT,
    is_completed BOOLEAN DEFAULT false,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE CASCADE
);

-- 5. timetables
CREATE TABLE IF NOT EXISTS timetables (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID,
    title VARCHAR(100),
    week_start_date DATE,
    is_ai_generated BOOLEAN DEFAULT true,
    is_active BOOLEAN DEFAULT true,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

-- 6. timetable_slots
CREATE TABLE IF NOT EXISTS timetable_slots (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    timetable_id UUID,
    subject_id UUID,
    day_of_week INTEGER CHECK (day_of_week >= 0 AND day_of_week <= 6),
    slot_date DATE,
    start_time TIME,
    end_time TIME,
    topic VARCHAR(200),
    is_completed BOOLEAN DEFAULT false,
    notes TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (timetable_id) REFERENCES timetables(id) ON DELETE CASCADE,
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE CASCADE
);

-- 7. materials (V1 + V2 columns combined)
CREATE TABLE IF NOT EXISTS materials (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID,
    subject_id UUID,
    title VARCHAR(200),
    file_name VARCHAR(255),
    file_url TEXT,
    file_type VARCHAR(50),
    material_type VARCHAR(50),
    file_size_bytes BIGINT,
    ai_summary TEXT,
    ai_categorized_subject VARCHAR(100),
    upload_date TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    -- V2 columns
    processing_status VARCHAR(30) DEFAULT 'PENDING',
    extracted_topics TEXT,
    extracted_chapters TEXT,
    extracted_keywords TEXT,
    extracted_text TEXT,
    overall_difficulty VARCHAR(20),
    difficulty_score INTEGER,
    difficulty_reason TEXT,
    error_message TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE SET NULL
);

-- 8. subscriptions
CREATE TABLE IF NOT EXISTS subscriptions (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    version BIGINT DEFAULT 0,
    student_id UUID,
    plan_type VARCHAR(50),
    razorpay_order_id VARCHAR(100),
    razorpay_payment_id VARCHAR(100),
    razorpay_subscription_id VARCHAR(100),
    amount_paise INTEGER,
    currency VARCHAR(10) DEFAULT 'INR',
    status VARCHAR(30),
    started_at TIMESTAMP,
    expires_at TIMESTAMP,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uq_subscriptions_student UNIQUE (student_id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

-- 9. chat_history
CREATE TABLE IF NOT EXISTS chat_history (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID,
    session_id VARCHAR(100),
    role VARCHAR(20),
    message TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

-- 10. performance_snapshots
CREATE TABLE IF NOT EXISTS performance_snapshots (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID,
    snapshot_date DATE,
    overall_percentage DECIMAL(5,2),
    study_hours_week DECIMAL(5,1),
    tasks_completed INTEGER,
    ai_recommendations TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

-- V3: study_rooms
CREATE TABLE IF NOT EXISTS study_rooms (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    room_code VARCHAR(30) NOT NULL,
    owner_id UUID NOT NULL,
    subject_id UUID,
    subject_name VARCHAR(100),
    topic VARCHAR(200),
    duration_minutes INTEGER DEFAULT 50,
    max_participants INTEGER DEFAULT 4,
    status VARCHAR(20) DEFAULT 'ACTIVE',
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    expires_at TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uq_study_rooms_code UNIQUE (room_code),
    FOREIGN KEY (owner_id) REFERENCES students(id) ON DELETE CASCADE,
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE SET NULL
);

-- V3: study_room_participants
CREATE TABLE IF NOT EXISTS study_room_participants (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    room_id UUID NOT NULL,
    student_id UUID NOT NULL,
    student_name VARCHAR(100),
    avatar_url TEXT,
    is_owner BOOLEAN DEFAULT false,
    joined_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    CONSTRAINT uq_room_student UNIQUE (room_id, student_id),
    FOREIGN KEY (room_id) REFERENCES study_rooms(id) ON DELETE CASCADE,
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

-- V3: study_room_messages
CREATE TABLE IF NOT EXISTS study_room_messages (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    room_id UUID NOT NULL,
    sender_id UUID,
    sender_name VARCHAR(100),
    message TEXT NOT NULL,
    is_ai BOOLEAN DEFAULT false,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (room_id) REFERENCES study_rooms(id) ON DELETE CASCADE,
    FOREIGN KEY (sender_id) REFERENCES students(id) ON DELETE SET NULL
);

-- V7: study_evidence_submissions
CREATE TABLE IF NOT EXISTS study_evidence_submissions (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    timetable_slot_id UUID NOT NULL,
    student_id UUID NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_url TEXT NOT NULL,
    file_type VARCHAR(100),
    file_size_bytes BIGINT,
    verification_status VARCHAR(30) NOT NULL,
    score INT,
    summary TEXT,
    matched_topics TEXT,
    missing_topics TEXT,
    feedback TEXT,
    confidence INT,
    verified_at TIMESTAMP,
    is_used_for_completion BOOLEAN DEFAULT FALSE,
    submitted_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (timetable_slot_id) REFERENCES timetable_slots(id) ON DELETE CASCADE,
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_evidence_slot_student ON study_evidence_submissions(timetable_slot_id, student_id);
CREATE INDEX IF NOT EXISTS idx_evidence_status ON study_evidence_submissions(verification_status);

-- V8: slot_revisions
CREATE TABLE IF NOT EXISTS slot_revisions (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    timetable_slot_id UUID NOT NULL,
    student_id UUID NOT NULL,
    topic VARCHAR(200) NOT NULL,
    summary TEXT,
    key_concepts TEXT,
    important_formulas TEXT,
    quiz_questions TEXT,
    weak_areas TEXT,
    quick_revision_points TEXT,
    score INT,
    is_completed BOOLEAN DEFAULT FALSE,
    completed_at TIMESTAMP,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (timetable_slot_id) REFERENCES timetable_slots(id) ON DELETE CASCADE,
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_revisions_slot_student ON slot_revisions(timetable_slot_id, student_id);
CREATE INDEX IF NOT EXISTS idx_revisions_completion ON slot_revisions(is_completed);

-- ============================================================
-- SEED DEMO DATA FOR LOCAL FACULTY DEMONSTRATION
-- Insert-once: guarded by WHERE NOT EXISTS so re-running this script against the now file-based
-- (persistent) H2 database neither raises a duplicate-key error nor resets the demo student. Real
-- users are created on first login by their Firebase UID and are never touched by this seed.
-- ============================================================
INSERT INTO students (id, firebase_uid, full_name, email, college_name, department, semester, available_hours_per_day, is_premium, study_streak)
SELECT '123e4567-e89b-12d3-a456-426614174000', 'faculty-demo-uid', 'Faculty Demo Student', 'demo.student@university.edu', 'National Institute of Technology', 'Computer Science & Engineering', 6, 4.0, true, 5
WHERE NOT EXISTS (SELECT 1 FROM students WHERE firebase_uid = 'faculty-demo-uid');


CREATE TABLE IF NOT EXISTS student_visit_days (
    student_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    active_date DATE NOT NULL,
    PRIMARY KEY (student_id, active_date)
);

INSERT INTO student_visit_days (student_id, active_date)
SELECT student_id, CAST(stamp AT TIME ZONE 'Asia/Kolkata' AS DATE)
FROM (
    SELECT id student_id, created_at stamp FROM students
    UNION ALL SELECT student_id, created_at FROM subjects
    UNION ALL SELECT student_id, created_at FROM exams
    UNION ALL SELECT student_id, created_at FROM chat_history
    UNION ALL SELECT student_id, created_at FROM marks
    UNION ALL SELECT student_id, upload_date FROM materials
    UNION ALL SELECT student_id, joined_at FROM study_room_participants
    UNION ALL SELECT sender_id, created_at FROM study_room_messages
    UNION ALL SELECT student_id, submitted_at FROM study_evidence_submissions
) activity
WHERE student_id IS NOT NULL AND stamp IS NOT NULL AND stamp <= now()
AND student_id IN (SELECT id FROM students)
ON CONFLICT DO NOTHING;


-- V8 / V12 local parity: video cache, material_quizzes, chat_history recommended_videos
CREATE TABLE IF NOT EXISTS timetable_video_recommendations_cache (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    cache_key VARCHAR(255) NOT NULL UNIQUE,
    student_id UUID,
    timetable_slot_id UUID,
    topic VARCHAR(255) NOT NULL,
    chapter VARCHAR(255),
    subject_name VARCHAR(255),
    recommendations_json TEXT NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE SET NULL,
    FOREIGN KEY (timetable_slot_id) REFERENCES timetable_slots(id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS material_quizzes (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    material_id UUID NOT NULL,
    student_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    difficulty VARCHAR(20) DEFAULT 'MEDIUM' NOT NULL,
    focus_topic VARCHAR(200),
    quiz_questions TEXT NOT NULL,
    total_questions INTEGER NOT NULL,
    last_score INTEGER,
    attempts_count INTEGER DEFAULT 0 NOT NULL,
    last_selected_answers TEXT,
    completed_at TIMESTAMP,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (material_id) REFERENCES materials(id) ON DELETE CASCADE,
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

ALTER TABLE chat_history ADD COLUMN IF NOT EXISTS recommended_videos TEXT;


-- V13 local parity
ALTER TABLE students ADD COLUMN IF NOT EXISTS calendar_sync_token VARCHAR(128);

CREATE TABLE IF NOT EXISTS study_room_quiz_battles (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    room_id UUID NOT NULL,
    started_by_id UUID NOT NULL,
    started_by_name VARCHAR(120) NOT NULL,
    material_id UUID,
    topic VARCHAR(255) NOT NULL,
    questions_json TEXT NOT NULL,
    total_questions INTEGER DEFAULT 5 NOT NULL,
    status VARCHAR(20) DEFAULT 'ACTIVE' NOT NULL,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    expires_at TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (room_id) REFERENCES study_rooms(id) ON DELETE CASCADE,
    FOREIGN KEY (started_by_id) REFERENCES students(id) ON DELETE CASCADE,
    FOREIGN KEY (material_id) REFERENCES materials(id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS study_room_quiz_scores (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    battle_id UUID NOT NULL,
    student_id UUID NOT NULL,
    student_name VARCHAR(120) NOT NULL,
    score_percent INTEGER NOT NULL,
    correct_count INTEGER NOT NULL,
    total_questions INTEGER NOT NULL,
    time_taken_seconds INTEGER DEFAULT 0 NOT NULL,
    answers_json TEXT,
    submitted_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_room_battle_student UNIQUE (battle_id, student_id),
    FOREIGN KEY (battle_id) REFERENCES study_room_quiz_battles(id) ON DELETE CASCADE,
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS focus_sessions (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID NOT NULL,
    subject_id UUID,
    timetable_slot_id UUID,
    topic VARCHAR(255),
    mode VARCHAR(30) DEFAULT 'POMODORO' NOT NULL,
    focus_minutes INTEGER DEFAULT 25 NOT NULL,
    break_minutes INTEGER DEFAULT 5 NOT NULL,
    completed_blocks INTEGER DEFAULT 1 NOT NULL,
    distraction_count INTEGER DEFAULT 0 NOT NULL,
    soundscape VARCHAR(40) DEFAULT 'off' NOT NULL,
    completed BOOLEAN DEFAULT true NOT NULL,
    started_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    ended_at TIMESTAMP,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE SET NULL,
    FOREIGN KEY (timetable_slot_id) REFERENCES timetable_slots(id) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS study_reminders (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID NOT NULL,
    title VARCHAR(255) NOT NULL,
    reminder_type VARCHAR(30) DEFAULT 'CUSTOM' NOT NULL,
    remind_at TIMESTAMP NOT NULL,
    lead_minutes INTEGER DEFAULT 30 NOT NULL,
    is_enabled BOOLEAN DEFAULT true NOT NULL,
    notes TEXT,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS mock_exams (
    id UUID NOT NULL DEFAULT RANDOM_UUID(),
    student_id UUID NOT NULL,
    subject_id UUID,
    exam_id UUID,
    title VARCHAR(255) NOT NULL,
    syllabus_topics TEXT,
    duration_minutes INTEGER DEFAULT 30 NOT NULL,
    total_marks INTEGER DEFAULT 20 NOT NULL,
    sections_json TEXT NOT NULL,
    questions_json TEXT NOT NULL,
    status VARCHAR(20) DEFAULT 'READY' NOT NULL,
    score_percent INTEGER,
    earned_marks INTEGER,
    weak_topics_json TEXT,
    diagnosis_summary TEXT,
    time_spent_seconds INTEGER,
    answers_json TEXT,
    started_at TIMESTAMP,
    completed_at TIMESTAMP,
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (student_id) REFERENCES students(id) ON DELETE CASCADE,
    FOREIGN KEY (subject_id) REFERENCES subjects(id) ON DELETE SET NULL,
    FOREIGN KEY (exam_id) REFERENCES exams(id) ON DELETE SET NULL
);
