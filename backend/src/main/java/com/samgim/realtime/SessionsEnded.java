package com.samgim.realtime;

import java.util.Set;
import java.util.UUID;

/** 로그인 세션이 지워졌다. 커밋한 뒤 그 세션의 연결을 끊는다. */
public record SessionsEnded(Set<UUID> sessionIds) {}
