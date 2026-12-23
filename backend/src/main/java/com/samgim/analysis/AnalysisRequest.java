package com.samgim.analysis;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.samgim.common.Exercise;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

record AnalysisRequest(
        @NotNull(message = "종목을 입력해 주세요.") Exercise exercise,
        @NotNull(message = "측정 코드 버전을 입력해 주세요.")
        @Pattern(regexp = "^[A-Za-z0-9.-]{1,20}$", message = "버전은 영문, 숫자, 점, 하이픈으로 1~20자를 입력해 주세요.")
        String analyzerVersion,
        @NotNull(message = "측정 항목을 입력해 주세요.")
        List<@NotNull(message = "측정 항목을 입력해 주세요.") @Valid Measurement> measurements,
        @Valid Pain pain) {

    @JsonCreator
    static AnalysisRequest from(@JsonProperty("exercise") Exercise exercise,
                                @JsonProperty("analyzerVersion") JsonNode version,
                                @JsonProperty("measurements") List<Measurement> measurements,
                                @JsonProperty("pain") Pain pain) {
        String analyzerVersion = null;
        if (version != null && !version.isNull()) {
            analyzerVersion = version.isString() ? version.asString() : "";
        }
        return new AnalysisRequest(exercise, analyzerVersion, measurements, pain);
    }

    record Measurement(
            @NotNull(message = "측정 항목을 입력해 주세요.") Metric metric,
            @NotNull(message = "측정 시점을 입력해 주세요.") Phase phase,
            @NotNull(message = "회차별 측정값을 입력해 주세요.")
            @Size(min = 3, max = 30, message = "회차는 3~30개여야 합니다.")
            List<@NotNull(message = "회차별 측정값을 입력해 주세요.") @Valid Rep> reps) {
        ExerciseProtocol.Key key() {
            return new ExerciseProtocol.Key(metric, phase);
        }
    }

    record Rep(
            @NotNull(message = "회차 시각을 입력해 주세요.")
            @Min(value = 0, message = "회차 시각은 0 이상이어야 합니다.")
            @Max(value = 30000, message = "회차 시각은 30000 이하여야 합니다.")
            @JsonDeserialize(using = StrictInteger.class) Integer timeMs,
            @NotNull(message = "회차 측정값을 입력해 주세요.")
            @JsonDeserialize(using = StrictDecimal.class) BigDecimal value) {}

    record Pain(
            @NotNull(message = "통증 부위를 입력해 주세요.") PainPart part,
            @NotNull(message = "통증 정도를 입력해 주세요.")
            @Min(value = 1, message = "통증 정도는 1 이상이어야 합니다.")
            @Max(value = 10, message = "통증 정도는 10 이하여야 합니다.")
            @JsonDeserialize(using = StrictInteger.class) Integer level,
            @NotNull(message = "통증 시점을 입력해 주세요.") PainTiming timing) {}

    static final class StrictInteger extends ValueDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Integer.class, "JSON 정수를 입력해 주세요.");
            }
            return parser.getIntValue();
        }
    }

    static final class StrictDecimal extends ValueDeserializer<BigDecimal> {
        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.currentToken().isNumeric()) {
                return context.reportInputMismatch(BigDecimal.class, "JSON 숫자를 입력해 주세요.");
            }
            return parser.getDecimalValue();
        }
    }
}
