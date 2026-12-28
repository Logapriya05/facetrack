package com.facetrack.academics;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** One stay in a class. joinedAt EPOCH: from the start of the class; never null, because Hibernate drops a row whose columns are all null. leftAt null: still in it. */
@Embeddable
public record EnrollmentPeriod(@Column(name = "joined_at") Instant joinedAt, @Column(name = "left_at") Instant leftAt) {
    boolean covers(Instant moment) {
        return joinedAt.isBefore(moment) && (leftAt == null || !leftAt.isBefore(moment));
    }
}
