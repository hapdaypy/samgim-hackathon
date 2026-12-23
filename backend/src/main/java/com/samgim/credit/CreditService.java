package com.samgim.credit;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Cursors;
import com.samgim.common.InvalidInput;
import com.samgim.common.NotFound;
import com.samgim.common.TimeIdCursor;
import com.samgim.user.UserLocks;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class CreditService {
    private final CreditReader reader;
    private final CreditLedger ledger;
    private final UserLocks users;
    private final boolean chargeEnabled;

    CreditService(CreditReader reader, CreditLedger ledger, UserLocks users,
                  @Value("${app.credit.test-charge-enabled}") boolean chargeEnabled) {
        this.reader = reader;
        this.ledger = ledger;
        this.users = users;
        this.chargeEnabled = chargeEnabled;
    }

    @Transactional
    Charged charge(long memberId, ChargeRequest request) {
        if (!chargeEnabled) {
            throw new ApiException(HttpStatus.FORBIDDEN, "CHARGE_DISABLED", "지금은 충전할 수 없습니다.");
        }
        request.validate();
        if (users.lock(memberId).isEmpty()) {
            throw NotFound.create();
        }
        var clientChargeId = UUID.fromString(request.clientChargeId());
        var previous = reader.chargeOf(memberId, clientChargeId);
        if (previous.isPresent()) {
            if (previous.get().credits() != request.credits()) {
                throw InvalidInput.field("clientChargeId", "이미 사용한 충전 ID입니다.");
            }
            return new Charged(new ChargeResponse(previous.get(), reader.balance(memberId).balance()), false);
        }
        long id = ledger.charge(memberId, clientChargeId, request.credits());
        return new Charged(new ChargeResponse(reader.entry(id), reader.balance(memberId).balance()), true);
    }

    BalanceResponse balance(long memberId) {
        return reader.balance(memberId);
    }

    CursorPage<CreditEntryResponse> entries(long memberId, Integer size, String cursor) {
        return page(size, cursor, (after, limit) -> reader.entries(memberId, after, limit),
                last -> new TimeIdCursor(last.createdAt(), last.id()));
    }

    EarningsResponse earnings(long trainerId) {
        return reader.earnings(trainerId);
    }

    CursorPage<EarningEntryResponse> earningEntries(long trainerId, Integer size, String cursor) {
        return page(size, cursor, (after, limit) -> reader.earningEntries(trainerId, after, limit),
                last -> new TimeIdCursor(last.occurredAt(), last.id()));
    }

    private static <T> CursorPage<T> page(Integer size, String cursor, Query<T> query,
                                          Function<T, TimeIdCursor> position) {
        int limit = Cursors.resolveSize(size);
        var after = cursor == null ? null : TimeIdCursor.decode(cursor);
        var found = query.find(after, limit + 1);
        if (found.size() <= limit) {
            return new CursorPage<>(found, null);
        }
        var page = found.subList(0, limit);
        return new CursorPage<>(page, position.apply(page.getLast()).encode());
    }

    private interface Query<T> {
        List<T> find(TimeIdCursor after, int limit);
    }

    record Charged(ChargeResponse response, boolean created) {}
}
