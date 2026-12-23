package com.samgim.realtime;

/** 사용자의 첫 연결이 생기거나 마지막 연결이 끊겼다. */
public record PresenceChanged(long userId, boolean online) {}
