package com.samgim.call;

/** 통화가 만들어지거나 상태가 바뀌었다는 내부 이벤트. */
public record CallChanged(long callId) {}
