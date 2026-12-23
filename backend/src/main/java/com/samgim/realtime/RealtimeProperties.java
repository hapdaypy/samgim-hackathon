package com.samgim.realtime;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.realtime")
record RealtimeProperties(Duration authTimeout, Duration pingInterval, Duration pongTimeout) {}
