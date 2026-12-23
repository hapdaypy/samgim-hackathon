package com.samgim.analysis;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration
@EnableConfigurationProperties(AnalysisProperties.class)
class AnalysisConfiguration {
    @Bean
    @ConditionalOnMissingBean(FeedbackGenerator.class)
    FeedbackGenerator unconfiguredFeedbackGenerator() {
        return new UnconfiguredFeedbackGenerator();
    }
}
