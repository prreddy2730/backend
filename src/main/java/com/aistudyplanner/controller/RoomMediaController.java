package com.aistudyplanner.controller;

import com.aistudyplanner.exception.ResourceNotFoundException;
import com.aistudyplanner.model.entity.Student;
import com.aistudyplanner.repository.StudyRoomParticipantRepository;
import com.aistudyplanner.repository.StudyRoomRepository;
import com.aistudyplanner.security.CurrentStudent;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * Ephemeral WebRTC rendezvous for the single Spring instance. Media travels
 * between browsers. Each tab publishes only its latest description per peer.
 */
@RestController
@RequestMapping("/api/study-rooms")
@RequiredArgsConstructor
public class RoomMediaController {
    private final StudyRoomRepository rooms;
    private final StudyRoomParticipantRepository participants;
    private final Map<UUID, Map<UUID, Presence>> calls = new HashMap<>();

    @Value("${STUDY_TURN_URLS:}")
    private String turnUrls;
    @Value("${STUDY_TURN_SECRET:}")
    private String turnSecret;
    @Value("${STUDY_TURN_USERNAME:}")
    private String turnUsername;
    @Value("${STUDY_TURN_CREDENTIAL:}")
    private String turnCredential;

    public record Signal(@NotNull UUID to, @NotNull UUID negotiation,
                         @NotBlank @Pattern(regexp="offer|answer") String type,
                         @NotBlank @Size(max=32768) String sdp) {}
    public record Update(@NotNull UUID device, boolean microphone, boolean camera, boolean screen,
                         @NotNull @Size(max=20) List<@NotNull @Valid Signal> signals) {}
    public record Peer(UUID device, UUID studentId, boolean microphone, boolean camera,
                       boolean screen, Signal signal) {}
    public record Relay(List<String> urls, String username, String credential) {}
    public record Snapshot(List<Peer> peers, Relay relay) {}
    private record Presence(UUID student, Instant seen, Update update) {}

    @PreAuthorize("isAuthenticated()")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    @PostMapping("/{code}/media")
    public Snapshot sync(@CurrentStudent Student student, @PathVariable String code,
                         @RequestBody @Valid Update update) {
        var room = rooms.findByRoomCodeIgnoreCase(code.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Room not found"));
        if (!"ACTIVE".equals(room.getStatus()) ||
                (room.getExpiresAt() != null && !room.getExpiresAt().isAfter(OffsetDateTime.now()))) {
            throw new IllegalArgumentException("This study room has ended.");
        }
        var members = participants.findAllByRoomIdOrderByJoinedAtAsc(room.getId()).stream()
                .map(p -> p.getStudent().getId()).collect(Collectors.toSet());
        if (!members.contains(student.getId())) throw new AccessDeniedException("Join the room first.");
        return new Snapshot(exchange(room.getId(), student.getId(), members, update), relay(student.getId()));
    }

    @PreAuthorize("isAuthenticated()")
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    @DeleteMapping("/{code}/media")
    public void leaveMedia(@CurrentStudent Student student, @PathVariable String code,
                           @RequestParam UUID device) {
        var room = rooms.findByRoomCodeIgnoreCase(code.trim()).orElse(null);
        if (room != null) {
            removeDevice(room.getId(), student.getId(), device);
        }
    }

    synchronized void removeDevice(UUID room, UUID student, UUID device) {
        var devices = calls.get(room);
        if (devices == null) return;
        var existing = devices.get(device);
        if (existing != null && existing.student().equals(student)) {
            devices.remove(device);
        }
        if (devices.isEmpty()) {
            calls.remove(room);
        }
    }

    synchronized List<Peer> exchange(UUID room, UUID student, Set<UUID> members, Update update) {
        var now = Instant.now();
        var devices = calls.computeIfAbsent(room, key -> new HashMap<>());
        devices.values().removeIf(p -> !members.contains(p.student()) || p.seen().isBefore(now.minusSeconds(30)));
        var previous = devices.get(update.device());
        if (previous != null && !previous.student().equals(student))
            throw new AccessDeniedException("Device belongs to another member.");
        if (previous == null && devices.values().stream().filter(p -> p.student().equals(student)).count() >= 4)
            throw new IllegalArgumentException("Close unused room tabs or wait 30 seconds.");
        devices.put(update.device(), new Presence(student, now, update));
        List<Peer> peers = new ArrayList<>();
        devices.forEach((device, p) -> {
            if (device.equals(update.device())) return;
            var state = p.update();
            var signal = state.signals().stream().filter(s -> s.to().equals(update.device())).findFirst().orElse(null);
            peers.add(new Peer(device, p.student(), state.microphone(), state.camera(), state.screen(), signal));
        });
        return peers;
    }

    @Scheduled(fixedDelay = 30000)
    public synchronized void expire() {
        var cutoff = Instant.now().minusSeconds(30);
        calls.values().removeIf(devices -> {
            devices.values().removeIf(p -> p.seen().isBefore(cutoff));
            return devices.isEmpty();
        });
    }

    // coturn REST credentials are short lived. Static TURN credentials are also supported if configured.
    private Relay relay(UUID student) {
        if (turnUrls == null || turnUrls.isBlank()) return null;
        List<String> urls = Arrays.stream(turnUrls.split("[,;\\s]+"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
        if (urls.isEmpty()) return null;
        if (turnSecret != null && !turnSecret.isBlank()) {
            String name = (Instant.now().getEpochSecond() + 3600) + ":" + student;
            try {
                var mac = Mac.getInstance("HmacSHA1");
                mac.init(new SecretKeySpec(turnSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
                return new Relay(urls, name,
                        Base64.getEncoder().encodeToString(mac.doFinal(name.getBytes(StandardCharsets.UTF_8))));
            } catch (GeneralSecurityException ex) {
                throw new IllegalStateException("Could not issue media relay credentials", ex);
            }
        }
        if (turnUsername != null && !turnUsername.isBlank()
                && turnCredential != null && !turnCredential.isBlank()) {
            return new Relay(urls, turnUsername.trim(), turnCredential.trim());
        }
        return null;
    }
}
