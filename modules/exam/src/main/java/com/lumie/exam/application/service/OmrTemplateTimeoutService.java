package com.lumie.exam.application.service;

import com.lumie.exam.application.port.out.OmrTemplateAnalysisJobPersistencePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class OmrTemplateTimeoutService {
    private final OmrTemplateAnalysisJobPersistencePort jobs;

    @Transactional
    public int failStale(Instant cutoff) {
        int count = 0;
        for (var job : jobs.findStaleForUpdate(cutoff)) {
            job.getRegistration().failAnalysis(job.getGeneration(), job.getSourceDigest());
            if (job.fail()) count++;
        }
        return count;
    }
}
