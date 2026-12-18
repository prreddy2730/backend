package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.StudyRoomMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StudyRoomMessageRepository extends JpaRepository<StudyRoomMessage, UUID> {

    List<StudyRoomMessage> findTop100ByRoomIdOrderByCreatedAtDesc(UUID roomId);

    Optional<StudyRoomMessage> findByIdAndRoomId(UUID id, UUID roomId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE StudyRoomMessage m SET m.sender = NULL WHERE m.sender.id = :studentId")
    int clearSenderByStudentId(@Param("studentId") UUID studentId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM StudyRoomMessage m WHERE m.room.id IN :roomIds")
    int deleteByRoomIds(@Param("roomIds") List<UUID> roomIds);
}
