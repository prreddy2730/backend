package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.MaterialQuiz;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MaterialQuizRepository extends JpaRepository<MaterialQuiz, UUID> {

    Optional<MaterialQuiz> findTopByMaterialIdAndStudentIdOrderByCreatedAtDesc(UUID materialId, UUID studentId);

    Optional<MaterialQuiz> findByIdAndMaterialIdAndStudentId(UUID id, UUID materialId, UUID studentId);

    List<MaterialQuiz> findAllByStudentIdOrderByCreatedAtDesc(UUID studentId);
}
