package com.samgim.call;

import com.samgim.common.Role;

record CallParticipants(long memberId, long trainerId) {
    /** 참여자가 아니면 null. */
    Role roleOf(long userId) {
        if (userId == memberId) {
            return Role.MEMBER;
        }
        return userId == trainerId ? Role.TRAINER : null;
    }

    long peerOf(long userId) {
        return userId == memberId ? trainerId : memberId;
    }
}
