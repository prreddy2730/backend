CREATE TABLE IF NOT EXISTS student_visit_days (
    student_id UUID NOT NULL REFERENCES students(id) ON DELETE CASCADE,
    active_date DATE NOT NULL,
    PRIMARY KEY (student_id, active_date)
);
ALTER TABLE student_visit_days ENABLE ROW LEVEL SECURITY;

-- Only genuine dated account activity. Scheduled events and future plans are excluded.
INSERT INTO student_visit_days (student_id, active_date)
SELECT student_id, (stamp AT TIME ZONE 'Asia/Kolkata')::date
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
ON CONFLICT DO NOTHING;
