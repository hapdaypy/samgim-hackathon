package com.samgim.admin;

import java.time.Instant;

record AccountWarned(long userId, String reason, Instant warnedAt) {}
