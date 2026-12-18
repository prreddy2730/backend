package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.MockExam;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MockExamRepository extends JpaRepository<MockExam, UUID> {
    List<MockExam> findAllByStudentIdOrderByCreatedAtDesc(UUID studentId);
    Optional<MockExam> findByIdAndStudentId(UUID id, UUID studentId);
}
