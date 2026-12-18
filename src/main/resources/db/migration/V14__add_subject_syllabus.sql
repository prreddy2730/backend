-- V14: Store optional user syllabus / topics per subject for topic-divided timetable generation
ALTER TABLE subjects
    ADD COLUMN IF NOT EXISTS syllabus TEXT;
