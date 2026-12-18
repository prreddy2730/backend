package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.StudyRoomQuizBattle;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StudyRoomQuizBattleRepository extends JpaRepository<StudyRoomQuizBattle, UUID> {
    Optional<StudyRoomQuizBattle> findTopByRoomIdOrderByCreatedAtDesc(UUID roomId);
    Optional<StudyRoomQuizBattle> findByIdAndRoomId(UUID id, UUID roomId);
    List<StudyRoomQuizBattle> findAllByRoomId(UUID roomId);
}
