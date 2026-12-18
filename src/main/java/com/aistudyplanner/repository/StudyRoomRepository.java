package com.aistudyplanner.repository;

import com.aistudyplanner.model.entity.StudyRoom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StudyRoomRepository extends JpaRepository<StudyRoom, UUID> {

    Optional<StudyRoom> findByRoomCodeIgnoreCase(String roomCode);

    List<StudyRoom> findAllByOwnerIdOrderByCreatedAtDesc(UUID ownerId);

    @Query("SELECT r FROM StudyRoom r WHERE r.status = 'ACTIVE' ORDER BY r.createdAt DESC")
    List<StudyRoom> findActiveRooms();

    @Query("SELECT DISTINCT r FROM StudyRoom r LEFT JOIN r.participants p WHERE r.status = 'ACTIVE' AND (r.owner.id = :studentId OR p.student.id = :studentId) ORDER BY r.createdAt DESC")
    List<StudyRoom> findActiveRoomsForStudent(@Param("studentId") UUID studentId);

    @Query("SELECT r.id FROM StudyRoom r WHERE r.owner.id = :ownerId")
    List<UUID> findIdsByOwnerId(@Param("ownerId") UUID ownerId);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE StudyRoom r SET r.subject = NULL WHERE r.subject.id = :subjectId")
    int clearSubjectById(@Param("subjectId") UUID subjectId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM StudyRoom r WHERE r.owner.id = :ownerId")
    int deleteByOwnerId(@Param("ownerId") UUID ownerId);
}
