package com.samgim.analysis;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties({AnalysisProperties.class, FeedbackProperties.class, ClaudeProperties.class})
class AnalysisConfiguration {
    @Bean
    @ConditionalOnMissingBean(FeedbackGenerator.class)
    FeedbackGenerator feedbackGenerator(AnalysisProperties analysis, ClaudeProperties claude) {
        return claude.configured()
                ? new ClaudeFeedbackGenerator(claude, analysis.feedbackTimeout())
                : new UnconfiguredFeedbackGenerator();
    }
}
