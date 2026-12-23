package com.samgim.trainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.samgim.realtime.Connections;
import com.samgim.support.ApiTestSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class CallStatusFilterIntegrationTest extends ApiTestSupport {
    private static final String TRAINERS = PREFIX + "/trainers";
    private static final String MEMBER = "member1@example.com";

    @MockitoBean Connections connections;
    @MockitoBean TrainerBusySource busySource;

    private long first;
    private long second;
    private long third;

    @BeforeEach
    void reset() {
        first = userId("trainer1@example.com");
        second = userId("trainer2@example.com");
        third = userId("trainer3@example.com");
        jdbc.update("UPDATE trainer_profiles SET is_available = true");
    }

    @Test
    void busyWinsAndAvailableNeedsBothTheSwitchAndAConnection() throws Exception {
        given(Set.of(first, second), Set.of(second));
        jdbc.update("UPDATE trainer_profiles SET is_available = false WHERE user_id = ?", second);

        as(MEMBER, get(TRAINERS))
                .andExpect(jsonPath("$.items[0].callStatus").value("AVAILABLE"))
                .andExpect(jsonPath("$.items[1].callStatus").value("BUSY"))
                .andExpect(jsonPath("$.items[2].callStatus").value("OFFLINE"));
        as(MEMBER, get(TRAINERS + "/{id}", second)).andExpect(jsonPath("$.callStatus").value("BUSY"));
        as("trainer2@example.com", get(TRAINERS + "/me"))
                .andExpect(jsonPath("$.callStatus").value("BUSY"))
                .andExpect(jsonPath("$.available").value(false));

        jdbc.update("UPDATE trainer_profiles SET is_available = false WHERE user_id = ?", first);
        assertThat(walk("OFFLINE")).containsExactly(first, third);
        assertThat(walk("AVAILABLE")).isEmpty();
    }

    @Test
    void filtersAndPaginatesAvailableTrainers() throws Exception {
        given(Set.of(first, second, third), Set.of(second));

        assertThat(walk("AVAILABLE")).containsExactly(first, third);
        assertThat(walk("BUSY")).containsExactly(second);
        assertThat(walk("OFFLINE")).isEmpty();
    }

    @Test
    void filtersAndPaginatesBusyTrainersEvenWhenNobodyIsOnline() throws Exception {
        given(Set.of(), Set.of(first, third));

        assertThat(walk("BUSY")).containsExactly(first, third);
        assertThat(walk("OFFLINE")).containsExactly(second);
        assertThat(walk("AVAILABLE")).isEmpty();
    }

    @Test
    void filtersAndPaginatesOfflineTrainersWhenNobodyIsBusy() throws Exception {
        given(Set.of(second), Set.of());

        assertThat(walk("OFFLINE")).containsExactly(first, third);
        assertThat(walk("AVAILABLE")).containsExactly(second);
        assertThat(walk("BUSY")).isEmpty();
    }

    private void given(Set<Long> online, Set<Long> busy) {
        when(connections.onlineUserIds()).thenReturn(online);
        when(busySource.busyTrainerIds()).thenReturn(busy);
    }

    /** size=1로 끝까지 넘기며 모든 항목의 상태가 거른 값과 같은지 확인한다. */
    private List<Long> walk(String callStatus) throws Exception {
        List<Long> visited = new ArrayList<>();
        String cursor = null;
        do {
            var request = get(TRAINERS).param("callStatus", callStatus).param("size", "1");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            var page = body(as(MEMBER, request).andExpect(status().isOk()));
            for (var item : page.get("items")) {
                assertThat(item.get("callStatus").asString()).isEqualTo(callStatus);
                visited.add(item.get("id").asLong());
            }
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
            assertThat(visited).hasSizeLessThanOrEqualTo(3);
        } while (cursor != null);
        return visited;
    }
}
