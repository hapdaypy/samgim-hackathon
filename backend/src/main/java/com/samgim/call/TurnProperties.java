package com.samgim.call;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.turn")
record TurnProperties(List<String> urls, String secret, String stunUrl) {}
