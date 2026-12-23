package com.samgim.trainer;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.samgim.common.ApiException;
import com.samgim.common.CursorPage;
import com.samgim.common.Exercise;
import com.samgim.trainer.TrainerService.AvailabilityResponse;
import com.samgim.trainer.TrainerService.PhotoResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/trainers")
class TrainerController {
    private final TrainerService trainers;

    TrainerController(TrainerService trainers) {
        this.trainers = trainers;
    }

    @GetMapping
    CursorPage<TrainerResponse> list(@RequestParam(required = false) String exercise,
                                     @RequestParam(required = false) String callStatus,
                                     @RequestParam(required = false) Integer maxCallPrice,
                                     @RequestParam(required = false) Integer size,
                                     @RequestParam(required = false) String cursor) {
        return trainers.list(parseFilter(Exercise.class, exercise), parseFilter(CallStatus.class, callStatus),
                maxCallPrice, size, cursor);
    }

    @GetMapping("/{trainerId}")
    TrainerResponse detail(@PathVariable long trainerId) {
        return trainers.detail(trainerId);
    }

    @GetMapping("/me")
    MyTrainerResponse me(@AuthenticationPrincipal Jwt jwt) {
        return trainers.me(Long.parseLong(jwt.getSubject()));
    }

    @PutMapping("/me")
    MyTrainerResponse update(@AuthenticationPrincipal Jwt jwt, @RequestBody TrainerProfileRequest request) {
        return trainers.update(Long.parseLong(jwt.getSubject()), request.validated());
    }

    @PutMapping("/me/photo")
    PhotoResponse changePhoto(@AuthenticationPrincipal Jwt jwt, @RequestParam("file") MultipartFile file) {
        return trainers.changePhoto(Long.parseLong(jwt.getSubject()), file);
    }

    @DeleteMapping("/me/photo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deletePhoto(@AuthenticationPrincipal Jwt jwt) {
        trainers.deletePhoto(Long.parseLong(jwt.getSubject()));
    }

    @PutMapping("/me/availability")
    AvailabilityResponse updateAvailability(@AuthenticationPrincipal Jwt jwt,
                                            @Valid @RequestBody AvailabilityRequest request) {
        return trainers.updateAvailability(Long.parseLong(jwt.getSubject()), request.available());
    }

    private static <E extends Enum<E>> E parseFilter(Class<E> type, String value) {
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "입력값을 확인해 주세요.");
        }
    }

    record AvailabilityRequest(@NotNull(message = "통화 가능 여부를 입력해 주세요.") Boolean available) {
        @JsonCreator
        static AvailabilityRequest from(@JsonProperty("available") JsonNode available) {
            if (available == null || available.isNull()) {
                return new AvailabilityRequest(null);
            }
            if (!available.isBoolean()) {
                throw new IllegalArgumentException("available은 boolean이어야 합니다.");
            }
            return new AvailabilityRequest(available.asBoolean());
        }
    }
}
