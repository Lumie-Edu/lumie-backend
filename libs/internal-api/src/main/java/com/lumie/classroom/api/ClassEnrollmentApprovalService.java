package com.lumie.classroom.api;

import java.util.List;

/** Class-owned lookup and write contract for a previously approved enrollment. */
public interface ClassEnrollmentApprovalService {
    List<ClassTarget> findExactClassTargets(String name);

    boolean hasEnrollment(long classId, long studentId);

    boolean enrollConfirmed(ClassTarget target, long studentId);

    record ClassTarget(long classId, long version, String name) {}
}
