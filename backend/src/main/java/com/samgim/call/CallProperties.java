package com.samgim.call;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.call")
record CallProperties(Duration assignmentTimeout, Duration autoTimeout, Duration readyTimeout,
                      Duration directLifetime, Duration sweepInterval,
                      Duration connectTimeout, Duration peerLeftTimeout) {}
