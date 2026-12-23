package com.samgim.analysis;

import com.samgim.common.CursorPage;
import com.samgim.common.Role;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/analyses")
class AnalysisController {
    private final AnalysisService analyses;

    AnalysisController(AnalysisService analyses) {
        this.analyses = analyses;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AnalysisResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AnalysisRequest request) {
        return analyses.create(Long.parseLong(jwt.getSubject()), request);
    }

    @GetMapping
    CursorPage<AnalysisResponse.Item> list(@AuthenticationPrincipal Jwt jwt,
                                           @RequestParam(required = false) String exercise,
                                           @RequestParam(required = false) String from,
                                           @RequestParam(required = false) String to,
                                           @RequestParam(required = false) Integer size,
                                           @RequestParam(required = false) String cursor) {
        return analyses.list(Long.parseLong(jwt.getSubject()), exercise, from, to, size, cursor);
    }

    @GetMapping("/{analysisId}")
    AnalysisResponse detail(@AuthenticationPrincipal Jwt jwt, @PathVariable long analysisId) {
        return analyses.detail(Long.parseLong(jwt.getSubject()), Role.valueOf(jwt.getClaimAsString("role")), analysisId);
    }
}
