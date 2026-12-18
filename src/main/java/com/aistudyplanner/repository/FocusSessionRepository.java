package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.FocusSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface FocusSessionRepository extends JpaRepository<FocusSession, UUID> {
    List<FocusSession> findTop20ByStudentIdOrderByStartedAtDesc(UUID studentId);
    List<FocusSession> findAllByStudentIdAndStartedAtAfterOrderByStartedAtDesc(UUID studentId, OffsetDateTime after);
    List<FocusSession> findAllByStudentIdOrderByStartedAtDesc(UUID studentId);
    Optional<FocusSession> findByIdAndStudentId(UUID id, UUID studentId);
}
