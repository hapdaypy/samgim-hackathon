package com.samgim.admin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

class AdminAccessTest extends AdminTestSupport {
    @ParameterizedTest
    @CsvSource({
            "GET, /admin/trainers", "GET, /admin/trainers/1", "POST, /admin/trainers/1/approval",
            "GET, /admin/reports", "GET, /admin/reports/1", "GET, /admin/reports/1/messages",
            "POST, /admin/reports/1/resolve", "GET, /admin/users", "POST, /admin/users/1/suspend",
            "POST, /admin/users/1/unsuspend", "GET, /admin/summary", "GET, /admin/cleanup-jobs",
            "POST, /admin/cleanup-jobs/1/complete"})
    void membersAndTrainersGet403AndAnonymousGets401(String method, String path) throws Exception {
        var http = HttpMethod.valueOf(method);
        assertError(as(createMember(), json(request(http, PREFIX + path), "{}")), 403, "FORBIDDEN");
        assertError(as(createTrainer(), json(request(http, PREFIX + path), "{}")), 403, "FORBIDDEN");
        assertError(perform(json(request(http, PREFIX + path), "{}")), 401, "UNAUTHORIZED");
    }
}
