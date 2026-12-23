# 10 AI 피드백

## 요청 검사와 저장
- [x] I-01 `V11__feedback_detail.sql`: analyses 컬럼 추가, 기울기 둘 다 있거나 없는 CHECK. 기존 행 조회가 됨 → FeedbackIntegrationTest#requiresBothStartTiltColumnsOrNeither, #readsARecordFromBeforeThisFeatureAndListsItsVersion
- [x] I-02 `startTilt`, `depths`가 없거나 `null`이면 201이고 응답이 `null` → FeedbackIntegrationTest#acceptsMissingOrNullStartTiltAndDepths
- [x] I-03 `startTilt`: 하나만 있음, 문자열, ±90 초과는 400. ±90은 됨. 90.001은 반올림 전에 검사하므로 400 → FeedbackIntegrationTest#rejectsAnInvalidStartTilt, #acceptsTheBoundsAndRoundsTheStartTiltHalfUpBeforeTheNotice
- [x] I-04 `startTilt`는 소수 둘째 자리 HALF_UP(음수 포함). 안내 기준도 반올림한 값으로 판단(4.995 → 5.00이면 안내) → FeedbackIntegrationTest#acceptsTheBoundsAndRoundsTheStartTiltHalfUpBeforeTheNotice
- [x] I-05 `depths`: 개수가 다름, `null` 원소, 소수, 문자열, -1, 101은 400. 0과 100은 됨. 빈 배열은 400 → FeedbackIntegrationTest#rejectsInvalidDepths, #acceptsTheBoundsAndRoundsTheStartTiltHalfUpBeforeTheNotice
- [x] I-06 데드리프트·벤치프레스에 보내면 400 → FeedbackIntegrationTest#acceptsTheNewFieldsOnlyForSquat
- [x] I-07 새 필드를 넣어도 `level`, `value`, `overallLevel`이 같음 → FeedbackIntegrationTest#doesNotChangeTheJudgementWithTheNewFields

## summary
- [x] I-10 명세 예시의 요청이 예시의 `summary`와 글자까지 같음 → FeedbackIntegrationTest#producesTheSpecExampleFromTheSpecRequest
- [x] I-11 `BALANCED`가 아닌 것만, 고칠 순서대로 최대 3개. 앞 문장과 시점이 같으면 시점 생략, 다르면 다시 붙임 → FeedbackTextTest#joinsAtMostThreeSentencesAndRepeatsThePhaseOnlyWhenItChanges
- [x] I-12 데드리프트·벤치프레스는 "낮았어요" 문장이고 "서 있을 때보다"가 없음 → FeedbackTextTest#writesOneSentencePerItemSideAndDegree, #joinsAtMostThreeSentencesAndRepeatsThePhaseOnlyWhenItChanges
- [x] I-13 모두 `BALANCED`일 때 두 문장(`START_TILT` 안내가 있고 없음) → FeedbackTextTest#saysNothingConsistentWasSeenWhenAllAreBalanced
- [x] I-14 여섯 항목 × 양쪽 방향 × 두 정도의 문장 → FeedbackTextTest#writesOneSentencePerItemSideAndDegree

## 계산
- [x] I-20 먼저 고칠 항목: `NOTABLE` 우선 → 기준으로 나눈 크기(°와 % 비교) → 조합 순서 → FeedbackRulesTest#putsNotableFirstThenTheLargerRatioThenTheProtocolOrder
- [x] I-21 `steady`: 모든 회차가 기준 미만일 때만. 기준과 같은 회차가 있으면 아님. [-15,-15,15,15]는 칭찬·비교에서 빠짐 → FeedbackRulesTest#isSteadyOnlyWhenEveryRepIsBelowTheThreshold, FeedbackIntegrationTest#praisesOnlySteadyResultsWhenAllAreBalanced
- [x] I-22 `trend`: 3회면 `null`, 4회부터. 3°·6% 경계(같으면 해당). 반대 방향으로 기준 이상인 회차가 있으면 `null`. 왼쪽으로 치우친 경우도 맞음 → FeedbackRulesTest#comparesTheFirstTwoAndLastTwoRepsFromFourReps, #hasNoTrendForThreeRepsAnOppositeRepOrABalancedItem
- [x] I-23 `depthConsistency`: 1회 `null`, 차이 10 `VARIED`, 9 `STEADY` → FeedbackRulesTest#callsDepthVariedFromADifferenceOfTen
- [x] I-24 소수 계산은 화면용 `value`가 아니라 저장된 중앙값과 회차 값으로 함 → HistoryComparisonTest#describesTheChangeOfOneItem (중앙값 6.01은 화면값 6.0이지만 변화가 아님), FeedbackRulesTest#comparesTheFirstTwoAndLastTwoRepsFromFourReps

## 지난 기록 비교
- [x] I-30 같은 회원·종목의 바로 앞 기록 하나와만 비교. 버전이 다르거나 90일을 넘으면 더 오래된 것을 찾지 않음 → HistoryComparisonTest#usesOnlyARecordOfTheSameVersionWithin90Days, FeedbackIntegrationTest#comparesOnlyWithTheImmediatelyPreviousRecordOfTheSameMemberAndExercise
- [x] I-31 90일 경계, 다른 회원·다른 종목 기록은 쓰지 않음 → HistoryComparisonTest#usesOnlyARecordOfTheSameVersionWithin90Days, FeedbackIntegrationTest#comparesOnlyWithTheImmediatelyPreviousRecordOfTheSameMemberAndExercise
- [x] I-32 `IMPROVED`, `WORSENED` 3°·6% 경계. `SIDE_CHANGED`가 먼저 → HistoryComparisonTest#describesTheChangeOfOneItem
- [x] I-33 두 번 모두 `BALANCED`이거나 한쪽이 들쭉날쭉하면 변화가 아님 → HistoryComparisonTest#describesTheChangeOfOneItem, #ignoresAnItemThatWasUnsteadyEitherTime
- [x] I-34 고칠 항목의 변화 우선, 없으면 가장 큰 변화, 같으면 조합 순서 → HistoryComparisonTest#prefersTheFocusThenTheLargestChangeThenTheProtocolOrder
- [x] I-35 조사(이/가)와 시점이 둘인 종목의 시점 문구 → HistoryComparisonTest#describesTheChangeOfOneItem, #addsThePhaseForExercisesWithTwoPhasesAndMatchesByPhase
- [x] I-36 저장 뒤에 문장이 바뀌지 않음. 트레이너가 보면 `comparison`이 `null` → FeedbackIntegrationTest#keepsTheStoredComparisonAndHidesItFromTheTrainer

## 기본 문장과 안내
- [x] I-40 통증 7: `focus`, `comparison`, `good`, `accessory`가 `null`, 쉬라는 문장, `PAIN_STOP`. LLM을 부르지 않음 → FeedbackIntegrationTest#stopsForSeverePainWithoutCallingTheModel
- [x] I-41 통증 1과 6: 고정 문장, LLM을 부르지 않음, `PAIN_STOP` 없음. 모두 `BALANCED`면 `focus`가 `null` → FeedbackIntegrationTest#usesAFixedSentenceForMildPain
- [x] I-42 모두 `BALANCED`: `steady` 여부에 따른 `good`, 1회면 "이번 동작에서" → FeedbackIntegrationTest#praisesOnlySteadyResultsWhenAllAreBalanced
- [x] I-43 최근 24시간 20번이면 21번째는 부르지 않음. 검사에 실패한 호출도 셈. 24시간이 지난 것과 다른 회원의 호출은 세지 않음 → FeedbackIntegrationTest#callsTheModelAtMostTwentyTimesInADayPerMember
- [x] I-44 키 없음, 시간 초과, 예외, 답변 검사 실패는 201과 `TEMPLATE` → FeedbackIntegrationTest#usesTheTemplateWithoutCallingWhenThereIsNoKey, #fallsBackWhenTheModelIsSlowAndLogsNoContent, ClaudeFeedbackGeneratorTest#isUsedOnlyWhenAKeyIsSet
- [x] I-45 `START_TILT` ±5° 경계, 둘 다면 큰 쪽, 같으면 어깨. 안내 순서는 `PAIN_STOP` 다음 → FeedbackTextTest#noticesTheLargerStartTiltFromFiveDegrees, #putsPainStopBeforeStartTiltFromLevelSeven
- [x] I-46 1회만 했으면 응답 어디에도 "모든 반복"이 없음 → FeedbackIntegrationTest#neverSaysEveryRepForASingleRep, #praisesOnlySteadyResultsWhenAllAreBalanced

## LLM 호출
- [x] I-50 보내는 내용이 명세 예시와 같은 구조. 통증, `startTilt`, `depths` 값, ID, 이름, 지난 기록, 측정 수치가 없음 → FeedbackIntegrationTest#producesTheSpecExampleFromTheSpecRequest, ClaudeFeedbackGeneratorTest#sendsTheModelLimitsEffortSchemaAndInputWithoutTemperature
- [x] I-51 들쭉날쭉한 항목은 `issues`, `steady` 어디에도 없음 → FeedbackIntegrationTest#leavesUnsteadyItemsOutOfTheModelInput
- [x] I-52 모델 기본값 `claude-opus-5-6`, effort `low`, `max_tokens` 4000, 재시도 0, 제한 15초, `temperature` 없음, 구조화 출력(`accessoryCode` enum은 전체 목록) → ClaudeFeedbackGeneratorTest#sendsTheModelLimitsEffortSchemaAndInputWithoutTemperature, #failsOnceWithoutRetryingOnAServerError, #givesUpAtTheTimeLimitWithoutRetrying, #isUsedOnlyWhenAKeyIsSet
- [x] I-53 `end_turn`이 아니면(거절, 길이 초과) 실패로 봄 → ClaudeFeedbackGeneratorTest#failsUnlessTheTurnEndedNormally
- [x] I-54 LLM을 부르는 동안 DB 연결을 잡지 않음 → FeedbackIntegrationTest#holdsNoDatabaseConnectionWhileCallingTheModel
- [x] I-55 실패 로그에 측정값·답변 본문·키가 없음 → FeedbackIntegrationTest#fallsBackWhenTheModelIsSlowAndLogsNoContent
- [x] I-56 성공·실패 모두 `feedback_model`, `feedback_prompt_version`이 남고, 부르지 않았으면 `null` → FeedbackIntegrationTest#keepsTheSummaryWhenTheModelIsNotUsed, #callsTheModelAtMostTwentyTimesInADayPerMember, #stopsForSeverePainWithoutCallingTheModel

## 답변 검사 (어기면 전체를 버림)
- [x] I-60 빈 문장, 공백, 201자(200자는 됨, 이모지는 코드 포인트로 셈), `tips` 0개·3개 → AnswerCheckTest#rejectsBlankSentences, #rejectsMoreThan200CodePointsAndWrongTipCounts, #acceptsAnAnswerWithinTheLimits
- [x] I-61 `steady`가 없고 깊이가 `STEADY`가 아닌데 `good`이 있음 → AnswerCheckTest#rejectsPraiseWithoutGrounds
- [x] I-62 보내지 않은 보조 운동 `code` → AnswerCheckTest#rejectsAnAccessoryThatWasNotSent
- [x] I-63 `10°`, `5 도`, `20%`, `3퍼센트`, `2cm`, `10 kg`. "3번", "2세트"는 됨 → AnswerCheckTest#rejectsMeasurements, #acceptsOrdinaryWords
- [x] I-64 `왼쪽`, `왼발`, `오른쪽`, `오른 무릎`. "올바른", "오른다"는 됨 → AnswerCheckTest#rejectsSides, #acceptsOrdinaryWords
- [x] I-65 금지어 전체. `tips` 두 번째 문장에 있어도 잡음 → AnswerCheckTest#rejectsEveryBannedWordEvenInTheSecondTip

## 응답과 이전 기록
- [x] I-70 생성 응답과 상세 조회의 `feedback`, `notices`가 같음(`LLM`, `TEMPLATE` 모두) → FeedbackIntegrationTest#producesTheSpecExampleFromTheSpecRequest, #keepsTheSummaryWhenTheModelIsNotUsed
- [x] I-71 이전 기록은 새 항목이 `null`이고 `tips` 3개도 그대로 보임. `ELBOW_ANGLE_DIFF`가 있는 기록도 조회됨 → FeedbackIntegrationTest#readsARecordFromBeforeThisFeatureAndListsItsVersion
- [x] I-72 목록에는 `analyzerVersion`만 더해짐 → FeedbackIntegrationTest#readsARecordFromBeforeThisFeatureAndListsItsVersion
- [x] I-73 보조 운동의 이름·방법은 목록에서 가져옴 → FeedbackIntegrationTest#producesTheSpecExampleFromTheSpecRequest
