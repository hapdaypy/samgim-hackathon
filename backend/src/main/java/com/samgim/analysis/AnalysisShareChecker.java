package com.samgim.analysis;

public interface AnalysisShareChecker {
    boolean isSharedWith(long analysisId, long trainerId);
}
