package com.facetrack.recognition;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface RecognitionModelRepository extends JpaRepository<RecognitionModel, Long> {
    Optional<RecognitionModel> findByActiveTrue();
    boolean existsByModelVersion(String modelVersion);
    Optional<RecognitionModel> findByModelVersion(String modelVersion);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RecognitionModel m set m.active = false where m.active = true")
    int deactivateAll();
}
