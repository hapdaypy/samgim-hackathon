# 계획 2. AI 불균형 분석

명세: [02-analysis.md](../api/02-analysis.md). 생성·목록·상세는 **이미 구현됐다.** 판정과 검증 코드는 건드리지 않는다.

## 구현 위치

| 기능 | 코드 (`analysis/`) |
|---|---|
| 요청 형식, 회차·시점 검증 | `AnalysisRequest`, `AnalysisInput`, `ExerciseProtocol` |
| 중앙값, 판정, 방향, 대표 시점 | `ImbalanceEvaluator` |
| 피드백, 시간 초과, 기본 문장 | `FeedbackService`, `FeedbackGenerator` |
| 목록 기간·커서 | `AnalysisQuery` |
| 저장, 조회 | `AnalysisService` |

## 추가할 것 1: 다른 기능이 쓸 창구 (파트 B)

```java
public record AnalysisSummary(long id, Exercise exercise, Level overallLevel) {}

@Component
public class AnalysisDirectory {
    public boolean isOwnedBy(long analysisId, long memberId);
}
```

요약을 여러 건 읽는 곳(메시지, 통화 요청, 요청함)은 각자의 SQL에서 `analyses`를 join해 `AnalysisSummary`를 만든다.

## 추가할 것 2: 첨부받은 트레이너의 조회 (파트 B·C)

```java
public interface AnalysisShareChecker {
    boolean isSharedWith(long analysisId, long trainerId);
}
```

- `AnalysisService`는 `List<AnalysisShareChecker>`를 받는다. 역할이 `TRAINER`면 하나라도 `true`일 때 소유자와 관계없이 상세를 돌려주고, 아니면 404다. 회원은 지금처럼 자신의 것만 본다.

| 구현 | 조건 | 파트 |
|---|---|---|
| `chat/ThreadAnalysisShare` | 담당 대화의 메시지에 첨부됐고 상태가 `REQUESTED`, `WAITING_ANSWER`, `ANSWERED`, `CLOSED` | B |
| `call/CallAnalysisShare` | 자신의 배정이 `PENDING`·`ACCEPTED`인 자동 요청, 또는 자신을 지정했고 `WAITING`·`TRAINER_READY`·`ACCEPTED`인 요청에 첨부됨 | C |

## 하지 않는 것

- LLM 연결: 제공사가 정해지면 `FeedbackGenerator` 빈 하나만 추가하면 된다. 그 전에는 항상 `TEMPLATE`이다.
- `DELETE /analyses/{id}`: P1.

## 체크리스트

- [x] 명세의 스쿼트 예시가 피드백 문장을 빼고 응답 예시와 같음
- [x] 종목에 맞지 않거나 빠진 항목, 다른 회차 수, 1회 미만(빈 목록)은 400
- [x] 경계값(5·10·20) 판정, 짝수 회차 중앙값, 생성과 상세의 값이 같음
- [x] LLM 실패·시간 초과면 201과 `TEMPLATE`, 모두 균형이면 호출하지 않음
- [x] `pain` 생략 가능, `level` 0·11은 400
- [x] 기간 조회(한국 날짜, 92일, 한쪽만 보내면 400), 커서 경계
- [x] 다른 회원의 분석은 404
- [x] 대화에 첨부된 분석을 담당 트레이너가 볼 수 있고, 거절·취소 뒤와 다른 트레이너는 404 (B)
- [x] 통화 요청에 첨부된 분석을 배정·지정된 트레이너가 볼 수 있고, 거절·만료·취소 뒤에는 404 (C)
