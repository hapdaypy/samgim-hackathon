package com.samgim.analysis;

import org.springframework.stereotype.Component;

@Component
public class AnalysisDirectory {
    private final AnalysisRepository analyses;

    AnalysisDirectory(AnalysisRepository analyses) {
        this.analyses = analyses;
    }

    public boolean isOwnedBy(long analysisId, long memberId) {
        return analyses.findByIdAndUserId(analysisId, memberId).isPresent();
    }
}
