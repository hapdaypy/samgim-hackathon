package com.samgim.call;

import java.time.Instant;
import java.util.List;

record IceServersResponse(List<IceServer> iceServers, Instant expiresAt) {
    record IceServer(List<String> urls, String username, String credential) {}
}
