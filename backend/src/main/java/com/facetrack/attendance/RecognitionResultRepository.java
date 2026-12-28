package com.facetrack.attendance;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface RecognitionResultRepository extends JpaRepository<RecognitionResult, Long> {
    List<RecognitionResult> findBySessionIdAndDecisionAndDismissedAtIsNullOrderByCreatedAtDesc(Long sessionId, Decision decision);
    long countBySessionIdAndRequestedBy(Long sessionId, Long requestedBy);
    List<RecognitionResult> findBySessionIdOrderByIdAsc(Long sessionId);
}
