package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.StudyReminder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StudyReminderRepository extends JpaRepository<StudyReminder, UUID> {
    List<StudyReminder> findAllByStudentIdOrderByRemindAtAsc(UUID studentId);
    Optional<StudyReminder> findByIdAndStudentId(UUID id, UUID studentId);
}
