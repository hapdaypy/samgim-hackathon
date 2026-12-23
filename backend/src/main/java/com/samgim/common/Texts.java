package com.samgim.common;

public final class Texts {
    private Texts() {}

    public static boolean hasNul(String value) {
        return value.indexOf('\0') >= 0;
    }

    public static int length(String value) {
        return value.codePointCount(0, value.length());
    }
}
