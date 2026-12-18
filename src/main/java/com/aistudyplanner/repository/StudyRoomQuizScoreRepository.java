package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.StudyRoomQuizScore;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StudyRoomQuizScoreRepository extends JpaRepository<StudyRoomQuizScore, UUID> {
    List<StudyRoomQuizScore> findAllByBattleIdOrderByScorePercentDescTimeTakenSecondsAsc(UUID battleId);
    Optional<StudyRoomQuizScore> findByBattleIdAndStudentId(UUID battleId, UUID studentId);
}
