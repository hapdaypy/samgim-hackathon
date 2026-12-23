package com.samgim.credit;

import com.samgim.common.CursorPage;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CreditController {
    private final CreditService credits;

    CreditController(CreditService credits) {
        this.credits = credits;
    }

    @GetMapping("/credits")
    BalanceResponse balance(@AuthenticationPrincipal Jwt jwt) {
        return credits.balance(userId(jwt));
    }

    @GetMapping("/credits/entries")
    CursorPage<CreditEntryResponse> entries(@AuthenticationPrincipal Jwt jwt,
                                            @RequestParam(required = false) Integer size,
                                            @RequestParam(required = false) String cursor) {
        return credits.entries(userId(jwt), size, cursor);
    }

    @PostMapping("/credits/charges")
    ResponseEntity<ChargeResponse> charge(@AuthenticationPrincipal Jwt jwt, @RequestBody ChargeRequest request) {
        var charged = credits.charge(userId(jwt), request);
        return ResponseEntity.status(charged.created() ? HttpStatus.CREATED : HttpStatus.OK).body(charged.response());
    }

    @GetMapping("/trainers/me/earnings")
    EarningsResponse earnings(@AuthenticationPrincipal Jwt jwt) {
        return credits.earnings(userId(jwt));
    }

    @GetMapping("/trainers/me/earnings/entries")
    CursorPage<EarningEntryResponse> earningEntries(@AuthenticationPrincipal Jwt jwt,
                                                    @RequestParam(required = false) Integer size,
                                                    @RequestParam(required = false) String cursor) {
        return credits.earningEntries(userId(jwt), size, cursor);
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
