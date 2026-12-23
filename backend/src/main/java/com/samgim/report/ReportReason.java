package com.samgim.report;

enum ReportReason {
    ABUSE, SEXUAL_HARASSMENT, FALSE_CREDENTIAL, OTHER, OFF_PLATFORM, UNRELATED_MEDIA, NO_SERVICE;

    static ReportReason from(String name) {
        for (var reason : values()) {
            if (reason.name().equals(name)) {
                return reason;
            }
        }
        return null;
    }

    boolean trainerOnly() {
        return this == FALSE_CREDENTIAL || this == NO_SERVICE;
    }
}
