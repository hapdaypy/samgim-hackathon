package com.samgim.analysis;

/** analyses.feedback_detail에 저장하는 형식. */
record FeedbackDetail(String good, AnalysisResponse.Focus focus, AnalysisResponse.Comparison comparison,
                      String accessoryCode) {}
