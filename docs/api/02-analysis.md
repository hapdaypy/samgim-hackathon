# API 2. AI 불균형 분석

관련 요구사항: AI-01 ~ AI-08.

| 메서드 | 주소 | 설명 | 권한 | 우선순위 |
|---|---|---|---|---|
| POST | `/analyses` | 측정값과 통증 기록을 보내 판정과 피드백을 받는다 | 회원 | P0 |
| GET | `/analyses` | 분석 기록 목록 (마이페이지, 캘린더) | 회원 | P0 |
| GET | `/analyses/{analysisId}` | 분석 결과 상세 | 회원, 첨부받은 트레이너 | P0 |
| DELETE | `/analyses/{analysisId}` | 분석 기록 삭제 | 회원 | P1, 추후 작성 |

## 한눈에 보기

```
프론트: 영상 → 관절 좌표 추출 → 회차별 각도·위치 차이 계산
   │  POST /analyses  { 종목, 회차별 측정값 }
   ▼
서버: 검증 → 중앙값 계산 → 판정 → LLM 피드백 → 저장
   │  201  { 항목별 판정, 방향, 표시할 시점, 피드백 문장 }
   ▼
프론트: timeMs 장면에 치우친 부위를 표시하고 피드백을 보여줌
```

## 역할

| 프론트 | 서버 |
|---|---|
| 영상에서 자세 추출 (MediaPipe) | 입력값 검증 |
| 회차별 각도·위치 차이 측정 | 중앙값, 방향, 치우친 횟수 계산과 판정 |
| 분석할 수 없는 영상 걸러내기 | LLM 피드백 생성 |
| 관절선과 치우친 부위 표시 | 결과 저장 |

- 영상과 관절 좌표는 서버로 보내지 않는다.
- 분석할 수 없는 영상은 프론트가 이유를 안내하고 API를 부르지 않는다. 조건은 아래 '분석 불가 조건'에 있다.
- 셀카처럼 좌우가 뒤집힌 영상은 **프론트가 바로잡은 뒤** 측정값을 보낸다.
- **촬영 방향은 종목마다 하나다.** 스쿼트·데드리프트는 뒤에서, 벤치프레스는 누운 사람의 머리 쪽에서 발 쪽으로 찍는다. 영상은 종목당 1개, 30초 이하다. 프론트가 정면·뒷모습을 판별해 부호를 맞추므로 서버는 방향을 구분하지 않는다.
- **스쿼트의 측정값은 기준 자세와의 차이다.** 스쿼트만 해당한다. 데드리프트와 벤치프레스는 시작 자세부터 기울어진 것도 불균형으로 보므로 기준 자세의 값을 빼지 않는다.
- 참고 구현: `prototype/measure.js` (스쿼트). 프론트는 이 코드를 그대로 가져다 쓴다. 프론트가 고칠 내용은 맨 아래 [프론트 수정 사항](#프론트-수정-사항)에 있다.

## 측정 항목 `metric`

값에는 부호가 있다. **양수는 오른쪽, 음수는 왼쪽**이며, 화면이 아니라 **운동하는 사람의 몸 기준**이다.

| 값 | 이름 | 단위 | 양수의 의미 | 허용 범위 |
|---|---|---|---|---|
| `SHOULDER_TILT` | 어깨 기울기 | `DEGREE` | 오른쪽 어깨가 더 낮음 | -90 ~ 90 |
| `PELVIS_TILT` | 골반 기울기 | `DEGREE` | 골반 오른쪽이 더 낮음 | -90 ~ 90 |
| `PELVIS_SHIFT` | 골반의 좌우 쏠림 | `PERCENT` | 골반 중심이 두 발목의 중심보다 오른쪽에 있음 | -200 ~ 200 |
| `KNEE_INWARD_DIFF` | 좌우 무릎 모임 각도 차이 | `DEGREE` | 오른쪽 무릎이 더 안쪽으로 모임 | -90 ~ 90 |
| `WRIST_HEIGHT_DIFF` | 좌우 손목 높이 차이 | `PERCENT` | 오른쪽 손목이 더 낮음 | -200 ~ 200 |
| `ELBOW_ANGLE_DIFF` | 좌우 팔꿈치 각도 차이 | `DEGREE` | 오른쪽 팔꿈치가 더 굽혀짐 | -180 ~ 180 |

- `PERCENT`는 어깨너비를 100으로 본 비율이다. 어깨너비의 6.2%면 `6.2`를 보낸다.
- 각도는 영상의 가로세로 비율을 보정한 뒤 계산한다.

### 프론트 계산식

영상 픽셀 좌표 기준이다(x는 오른쪽, y는 아래쪽으로 커짐). MediaPipe의 0~1 좌표에는 영상의 가로·세로 픽셀을 곱한 뒤 쓴다. `R`은 몸의 오른쪽, `L`은 왼쪽 관절이다.

| 항목 | 계산식 |
|---|---|
| `SHOULDER_TILT` | `atan2(R어깨.y - L어깨.y, abs(R어깨.x - L어깨.x))`를 도(°)로 변환 |
| `PELVIS_TILT` | `atan2(R골반.y - L골반.y, abs(R골반.x - L골반.x))`를 도(°)로 변환 |
| `PELVIS_SHIFT` | `(두 발목 중심.x - 두 골반 중심.x) / 어깨너비 × 100`. **뒷모습이면 부호를 뒤집는다** |
| `KNEE_INWARD_DIFF` | `R무릎 모임 각도 - L무릎 모임 각도` |
| `WRIST_HEIGHT_DIFF` | `(R손목.y - L손목.y) / 두 손목 사이 거리 × 100`. 10%는 바가 약 6° 기운 것이다 |
| `ELBOW_ANGLE_DIFF` | 지금은 쓰지 않는다. 머리 쪽에서 찍으면 팔꿈치를 인식할 수 없다 |

- **무릎 모임 각도**: 같은 쪽 엉덩이-발목을 잇는 선에서 무릎이 벗어난 각도다. 몸 가운데 쪽으로 벗어나면 양수, 바깥쪽이면 음수다. 위치(%)로 재면 앉는 깊이와 카메라 위치에 따라 크게 흔들려서 각도로 잰다.
- **정면·뒷모습 판별**: 좌우 반전을 바로잡은 뒤 오른쪽 어깨가 화면 오른쪽에 있으면 뒷모습이다.
- **기준 자세 보정**: 첫 동작 전 기준 자세 장면들의 값(중앙값)을 측정 시점의 값에서 뺀다. 스쿼트만 뺀다. 스쿼트·데드리프트는 그 전에 발목→골반 선이 수직이 되도록 좌표를 돌려 카메라 기울기를 보정한다.
- 측정 시점의 값은 그 순간 앞뒤의 비슷한 자세 장면들의 중앙값으로 구해 흔들림을 줄인다.
- 어깨너비는 스쿼트는 같은 프레임, 데드리프트는 선 자세(처음 0.5초)의 두 어깨 사이 거리다. 데드리프트는 숙이면 어깨너비가 좁게 보여 값이 부풀려지기 때문이다.
- MediaPipe 관절 번호(왼쪽/오른쪽): 어깨 11/12, 팔꿈치 13/14, 손목 15/16, 골반 23/24, 무릎 25/26, 발목 27/28

## 측정 시점 `phase`와 종목별 조합

| 값 | 의미 |
|---|---|
| `BOTTOM` | 가장 내려간 순간 |
| `LIFT_OFF` | 바닥에서 드는 순간 |
| `LOCKOUT` | 다 일어선 순간 |
| `ASCENT_MID` | 올리는 중간 |

| 종목 | 시점 | 항목 | 보낼 개수 |
|---|---|---|---|
| `SQUAT` | `BOTTOM` | `SHOULDER_TILT`, `PELVIS_TILT`, `PELVIS_SHIFT`, `KNEE_INWARD_DIFF` | 항목 4 × 시점 1 = 4 |
| `DEADLIFT` | `LIFT_OFF`, `LOCKOUT` 각각 | `SHOULDER_TILT`, `PELVIS_TILT`, `PELVIS_SHIFT` | 항목 3 × 시점 2 = 6 |
| `BENCH_PRESS` | `BOTTOM`, `ASCENT_MID` 각각 | `WRIST_HEIGHT_DIFF` | 항목 1 × 시점 2 = 2 |

종목의 조합을 **빠짐없이 한 번씩** 보낸다. 균형으로 보이는 항목도 보낸다.

## 종목별 측정 기준

세 종목 모두 시험 영상으로 확인했다. 데드리프트와 벤치프레스는 한 사람이 맨몸(긴 우산)으로 찍은 1~2회짜리 영상 7개만 써서, 실제 바와 원판으로 더 확인해야 한다(`docs/plan/measure-check.md`).

**인식 모델**: 스쿼트는 pose lite(두 명까지), 데드리프트는 pose full(한 명만 추적), 벤치프레스는 hand landmarker를 쓴다. 벤치프레스를 머리 쪽에서 찍으면 얼굴과 어깨가 가려 pose 모델이 거의 인식하지 못한다.

| | 스쿼트 | 데드리프트 | 벤치프레스 |
|---|---|---|---|
| 촬영 | 뒤에서 전신 | 뒤에서 전신 | 머리 뒤 가운데, 벤치보다 조금 높은 곳에서 발 쪽으로. 카메라는 수평 |
| 기준 자세 | 첫 동작 전 바로 선 자세 1~2초 | 바를 잡기 전 바로 선 자세 1~2초 | 필요 없음. 팔을 다 편 자세로 시작하도록 안내만 한다 |
| 카메라 기울기 보정 | 좌표 회전 + 기준 자세 빼기 | 좌표 회전만. 처음 0.5초의 발목→골반 선을 수직으로 본다 | 없음. 카메라가 기울면 그대로 오차가 된다 |
| 반복을 찾는 신호 | 골반~발목 세로 거리 | 어깨~발목 세로 거리 | 양 손목의 평균 높이. 가장 높은 곳을 0, 가장 낮은 곳을 1로 본다 |
| 1회의 시작 | 신호가 기준 자세보다 20% 넘게 줄어듦 | 15% 넘게 줄어듦 | 0.75보다 내려감. 움직인 폭이 두 손목 거리의 15% 미만이면 반복이 없다고 본다 |
| 1회의 끝 | 기준 자세의 10% 안으로 돌아옴 | 다음 반복이 시작되기 직전. 마지막 반복은 영상 끝이며, 끝나기 전 기준 자세의 10% 안으로 돌아오지 않았으면 미완료로 보고 세지 않는다 | 0.25보다 올라옴 |
| 측정 시점 | `BOTTOM`: 신호가 가장 작은 순간 | `LIFT_OFF`: 신호가 가장 작은 순간(바를 들기 직전) / `LOCKOUT`: `LIFT_OFF`부터 회차 끝까지 신호가 가장 큰 순간. 10% 안으로 돌아오는 순간에 끊으면 다 펴기 전에 잡히므로 회차 끝을 다음 반복 직전으로 둔다 | `BOTTOM`: 가장 내려간 순간 / `ASCENT_MID`: `BOTTOM` 뒤 처음으로 0.5보다 올라온 순간 |

- 신호는 앞뒤 2프레임씩 5프레임 중앙값으로 흔들림을 줄인 뒤 쓴다.
- 새 반복은 신호가 기준 자세의 10% 안으로 돌아온 뒤에만 시작된다. 그래서 데드리프트도 다 일어서지 않으면 다음 반복으로 세지 않는다.
- **측정 시점의 값**은 그 순간 하나가 아니라 비슷한 자세의 장면들의 중앙값이다. 최저·최고 시점은 극값과 3% 안쪽인 장면들, `ASCENT_MID`는 그 순간 앞뒤 2프레임이다. `timeMs`는 그 장면들의 가운데 프레임 시각이다.
- 첫 반복 전에 기준 자세가 0.5초 이상 없으면 분석 불가로 본다.

## 분석 불가 조건

하나라도 해당하면 프론트는 결과를 내지 않고 이유와 재촬영 방법을 보여준다. **API를 부르지 않는다.**

| 조건 | 기준 |
|---|---|
| 영상을 재생할 수 없음 | 브라우저가 열지 못하거나 길이를 알 수 없음 |
| 30초 초과 | |
| 관절이 잘 안 보임 | 측정에 필요한 양쪽 관절이 모두 보이는 프레임이 80% 미만 |
| 여러 사람 | 두 명 이상 잡힌 프레임이 10% 초과. 데드리프트는 5프레임마다 따로 세고, 벤치프레스는 손이 셋 이상이면 두 명으로 본다 |
| 옆모습 | 기준 자세에서 어깨너비가 몸통 길이(어깨~골반 세로 거리)의 50% 미만. 스쿼트·데드리프트만 |
| 반복 부족 | 완료한 반복이 없음(1회 미만) |
| 기준 자세 없음 | 첫 반복 전 기준 자세가 0.5초 미만. 스쿼트·데드리프트만 |

경고만 하고 결과는 내는 경우: 카메라나 몸이 10° 넘게 기울어 있음.

**촬영 방향에 대해**
- 스쿼트·데드리프트를 앞에서 찍은 영상도 측정 원리상 결과가 맞으므로 막지 않는다. 안내만 뒤에서 찍도록 한다.
- 벤치프레스는 머리 쪽에서 찍었다고 보고 화면 왼쪽 손을 몸의 왼손으로 정한다. 머리 쪽인지는 판별하지 않으며, 발 쪽에서 찍으면 좌우가 반대로 나온다.
- 벤치프레스에서 손이 화면 위로 나가면 위쪽 끝에 있는 것으로 보고 계산하고 경고를 보여준다. 실제보다 덜 치우친 것으로 나올 수 있다.
- **좌우 반전:** 저장된 영상이 실제로 좌우가 뒤집혔으면 `analyzeSquat`에 `mirrored: true`를 넘겨야 방향이 맞는다. 전면 카메라로 찍었다고 항상 뒤집히는 건 아니라서 사용자에게 직접 확인받는다. 프론트는 분석 전에 첫 장면의 양 어깨에 '왼쪽'·'오른쪽' 표시를 보여주고 "내 몸의 왼쪽·오른쪽과 맞나요?"를 묻는다. '반대예요'를 고르면 `true`다. 화면의 웹캠 촬영(`MediaRecorder`)은 뒤집히지 않으므로 묻지 않고 `false`다.

## 통증 기록 `pain`

선택 사항이다. 측정과 판정에는 쓰지 않고 기록으로만 저장한다. LLM에도 보내지 않는다.

| 필드 | 값 |
|---|---|
| `part` | `SHOULDER` 어깨, `ELBOW` 팔꿈치, `LOWER_BACK` 허리, `PELVIS` 골반, `KNEE` 무릎, `ANKLE` 발목 |
| `level` | 1~10 정수 |
| `timing` | `BEFORE` 운동 전, `DURING` 운동 중, `AFTER` 운동 직후, `NEXT_DAY` 운동 다음 날 |

`pain`을 보낼 때는 세 필드가 모두 필수다. 통증을 고르지 않았으면 `pain`을 빼거나 `null`로 보낸다.

## POST /analyses

### 프론트 → 서버: 요청

스쿼트 3회. `reps` 안의 값 하나가 1회 동작에서 잰 값이다. `pain`은 선택이며 없으면 빼거나 `null`로 보낸다.
```json
{
  "exercise": "SQUAT",
  "analyzerVersion": "1.1",
  "pain": { "part": "KNEE", "level": 4, "timing": "DURING" },
  "measurements": [
    { "metric": "SHOULDER_TILT", "phase": "BOTTOM",
      "reps": [{ "timeMs": 1800, "value": 1.1 }, { "timeMs": 5200, "value": -0.4 }, { "timeMs": 8700, "value": 0.9 }] },
    { "metric": "PELVIS_TILT", "phase": "BOTTOM",
      "reps": [{ "timeMs": 1800, "value": 7.2 }, { "timeMs": 5200, "value": 6.4 }, { "timeMs": 8700, "value": 8.1 }] },
    { "metric": "PELVIS_SHIFT", "phase": "BOTTOM",
      "reps": [{ "timeMs": 1800, "value": 13.5 }, { "timeMs": 5200, "value": 8.2 }, { "timeMs": 8700, "value": 14.0 }] },
    { "metric": "KNEE_INWARD_DIFF", "phase": "BOTTOM",
      "reps": [{ "timeMs": 1800, "value": -2.0 }, { "timeMs": 5200, "value": 1.5 }, { "timeMs": 8700, "value": -1.2 }] }
  ]
}
```

데드리프트 3회. 두 시점에서 재므로 같은 항목이 `phase`만 달리해 두 번 나온다.
```json
{
  "exercise": "DEADLIFT",
  "analyzerVersion": "1.1",
  "measurements": [
    { "metric": "SHOULDER_TILT", "phase": "LIFT_OFF",
      "reps": [{ "timeMs": 1200, "value": -4.1 }, { "timeMs": 5400, "value": -3.6 }, { "timeMs": 9800, "value": -4.8 }] },
    { "metric": "PELVIS_TILT", "phase": "LIFT_OFF",
      "reps": [{ "timeMs": 1200, "value": -1.2 }, { "timeMs": 5400, "value": 0.6 }, { "timeMs": 9800, "value": -0.9 }] },
    { "metric": "PELVIS_SHIFT", "phase": "LIFT_OFF",
      "reps": [{ "timeMs": 1200, "value": -6.3 }, { "timeMs": 5400, "value": -5.5 }, { "timeMs": 9800, "value": -7.0 }] },
    { "metric": "SHOULDER_TILT", "phase": "LOCKOUT",
      "reps": [{ "timeMs": 2600, "value": -1.5 }, { "timeMs": 6900, "value": -0.8 }, { "timeMs": 11300, "value": -2.0 }] },
    { "metric": "PELVIS_TILT", "phase": "LOCKOUT",
      "reps": [{ "timeMs": 2600, "value": 0.4 }, { "timeMs": 6900, "value": -0.7 }, { "timeMs": 11300, "value": 0.2 }] },
    { "metric": "PELVIS_SHIFT", "phase": "LOCKOUT",
      "reps": [{ "timeMs": 2600, "value": -2.1 }, { "timeMs": 6900, "value": -1.4 }, { "timeMs": 11300, "value": -3.0 }] }
  ]
}
```

벤치프레스 3회
```json
{
  "exercise": "BENCH_PRESS",
  "analyzerVersion": "1.1",
  "measurements": [
    { "metric": "WRIST_HEIGHT_DIFF", "phase": "BOTTOM",
      "reps": [{ "timeMs": 1500, "value": 1.8 }, { "timeMs": 4300, "value": -0.9 }, { "timeMs": 7200, "value": 2.2 }] },
    { "metric": "WRIST_HEIGHT_DIFF", "phase": "ASCENT_MID",
      "reps": [{ "timeMs": 2100, "value": 11.2 }, { "timeMs": 4900, "value": 10.4 }, { "timeMs": 7900, "value": 12.6 }] }
  ]
}
```

| 필드 | 조건 |
|---|---|
| `exercise` | 필수 |
| `analyzerVersion` | 필수, 20자 이하, 영문·숫자·`.`·`-`만. 프론트 측정 코드의 버전 |
| `measurements` | 필수, 위 종목별 조합과 정확히 일치 |
| `reps` | 1~30개. 모든 항목의 개수가 같다. `reps[i]`는 모든 항목에서 같은 i번째 반복이다 |
| `timeMs` | 0~30000 정수(밀리초), 영상 시작부터의 시간. 항목 안에서 **중복 없이 오름차순** |
| `pain` | 선택. 위 '통증 기록' 참고 |
| `value` | 항목별 허용 범위 안의 숫자. 서버는 받자마자 소수 둘째 자리로 반올림(HALF_UP)해서 모든 계산과 저장에 쓴다 |

**반복 연결 규칙** (어기면 400)
- 같은 `phase`의 항목들은 `reps[i].timeMs`가 모두 같다.
- 시점이 둘인 종목은 i번째 반복 안에서 앞 시점이 뒤 시점보다 이르고, 뒤 시점은 i+1번째 반복의 앞 시점보다 이르다. 데드리프트는 `LIFT_OFF` < `LOCKOUT`, 벤치프레스는 `BOTTOM` < `ASCENT_MID`다.

### 서버 → 프론트: 응답 201

위 스쿼트 요청의 응답이다. 다른 종목도 형식은 같고 `measurements`의 항목만 다르다.
```json
{
  "id": 501,
  "exercise": "SQUAT",
  "repCount": 3,
  "overallLevel": "SLIGHT",
  "pain": { "part": "KNEE", "level": 4, "timing": "DURING" },
  "measurements": [
    { "metric": "SHOULDER_TILT", "phase": "BOTTOM", "value": 0.9, "unit": "DEGREE",
      "level": "BALANCED", "direction": null, "affectedReps": 0, "timeMs": 8700 },
    { "metric": "PELVIS_TILT", "phase": "BOTTOM", "value": 7.2, "unit": "DEGREE",
      "level": "SLIGHT", "direction": "RIGHT", "affectedReps": 3, "timeMs": 1800 },
    { "metric": "PELVIS_SHIFT", "phase": "BOTTOM", "value": 13.5, "unit": "PERCENT",
      "level": "SLIGHT", "direction": "RIGHT", "affectedReps": 2, "timeMs": 1800 },
    { "metric": "KNEE_INWARD_DIFF", "phase": "BOTTOM", "value": 1.2, "unit": "DEGREE",
      "level": "BALANCED", "direction": null, "affectedReps": 0, "timeMs": 8700 }
  ],
  "feedback": {
    "source": "LLM",
    "summary": "가장 낮은 자세에서 골반이 오른쪽으로 기울고 오른쪽으로 쏠리는 모습이 보였어요.",
    "tips": ["내려갈 때 양발에 체중이 고르게 실리는지 느껴 보세요.", "무게를 낮추고 천천히 내려가며 골반 높이를 확인해 보세요."]
  },
  "createdAt": "2026-12-23T05:00:00Z"
}
```

| 필드 | 설명 |
|---|---|
| `level` | `BALANCED` 균형, `SLIGHT` 약간 치우침, `NOTABLE` 뚜렷하게 치우침 |
| `overallLevel` | 항목 중 가장 심한 `level` |
| `value` | 중앙값의 크기. 부호를 떼고 소수 첫째 자리로 반올림(HALF_UP) |
| `direction` | `LEFT`, `RIGHT`. 균형이면 `null` |
| `affectedReps` | 결과와 같은 방향으로 균형 기준을 넘은 횟수. 균형이면 0 |
| `timeMs` | 값이 중앙값에 가장 가까운 회차의 시점. 같으면 더 이른 회차. 프론트가 이 장면에 결과를 표시한다 |
| `feedback.source` | `LLM` 또는 `TEMPLATE`(미리 만든 문장) |
| `pain` | 받은 통증 기록. 없으면 `null` |

LLM이 실패하면 `feedback`만 이렇게 바뀐다.
```json
{
  "source": "TEMPLATE",
  "summary": "골반 기울기와 골반 쏠림에서 오른쪽으로 약간 치우침이 보였어요.",
  "tips": ["거울이나 영상으로 좌우 높이를 확인하며 천천히 움직여 보세요."]
}
```

### 서버 → 프론트: 에러

항목이 빠졌을 때 400
```json
{
  "code": "INVALID_INPUT",
  "message": "입력값을 확인해 주세요.",
  "fieldErrors": [{ "field": "measurements", "message": "SQUAT에 필요한 PELVIS_TILT(BOTTOM)가 없습니다." }]
}
```

| 상태 | code | 상황 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필드 조건 위반, 종목에 맞지 않는 항목, 빠지거나 중복된 항목 |
| 403 | `FORBIDDEN` | 트레이너가 `POST`를 호출함 |

LLM이 실패해도 에러가 아니라 `TEMPLATE` 피드백으로 201을 돌려준다. 응답이 최대 15초쯤 걸릴 수 있으므로 프론트는 진행 표시를 하고 버튼을 막아 중복 요청을 피한다.

## GET /analyses

마이페이지의 분석 기록과 캘린더에 쓴다. 본인 기록만 나온다.

| 쿼리 | 필수 | 설명 |
|---|---|---|
| `from`, `to` | X | 날짜(`YYYY-MM-DD`, 한국 시간). **둘 다 보내거나 둘 다 빼야 한다.** 빼면 기간 제한 없이 전체 |
| `exercise` | X | 종목으로 거르기 |
| `size`, `cursor` | X | 공통 규칙(기본 20, 최대 50) |

응답 200
```json
{
  "items": [
    {
      "id": 501,
      "exercise": "SQUAT",
      "repCount": 3,
      "overallLevel": "SLIGHT",
      "issues": [
        { "metric": "PELVIS_TILT", "phase": "BOTTOM", "level": "SLIGHT", "direction": "RIGHT" },
        { "metric": "PELVIS_SHIFT", "phase": "BOTTOM", "level": "SLIGHT", "direction": "RIGHT" }
      ],
      "pain": { "part": "KNEE", "level": 4, "timing": "DURING" },
      "createdAt": "2026-12-23T05:00:00Z"
    }
  ],
  "nextCursor": null
}
```

- `issues`: `BALANCED`가 아닌 항목만. 모두 균형이면 빈 배열이다.
- 캘린더는 `createdAt`을 한국 날짜로 바꿔 날짜별·종목별로 묶는다. 한 날짜에 여러 건이면 가장 최근 것을 보여준다.
- **기간:** `from` 00:00(한국 시간) 이상, `to` 다음 날 00:00 미만인 `createdAt`. `to` 날짜를 포함한다.
- **정렬:** `createdAt` 내림차순, 같으면 `id` 내림차순. `cursor`는 마지막 항목의 (`createdAt`, `id`)를 담는다.
- **캘린더:** 그 달 1일~말일로 부르고 `size=50`으로 `nextCursor`가 `null`이 될 때까지 이어서 부른다.
- 400 `INVALID_INPUT`: 둘 중 하나만 보냄, 날짜 형식 오류, `from`이 `to`보다 늦음, 기간이 92일 초과.

## GET /analyses/{analysisId}

응답 200: `POST /analyses`의 응답과 같은 형식이다.

| 볼 수 있는 사람 | 설명 |
|---|---|
| 분석한 회원 | 언제나 |
| 트레이너 | 회원이 영상 피드백 채팅이나 영상통화에 이 결과를 첨부한 경우. 첨부 규칙은 3·4번 명세에서 정한다. 그 전까지는 회원 본인만 볼 수 있다 |

- 볼 수 없는 사람이 부르면 존재를 숨기기 위해 404 `NOT_FOUND`를 돌려준다.
- 영상은 저장하지 않으므로 지난 결과 화면에는 영상과 관절선 없이 판정과 피드백만 보여준다.

## 판정 방법

항목마다 다음 순서로 계산한다. 기준 수치는 초기값이며 서버 설정에 둔다.

1. 회차별 `value`의 중앙값을 구한다. 개수가 짝수면 가운데 두 값의 평균이다.
2. 중앙값의 크기로 판정한다.

| 판정 | `DEGREE` | `PERCENT` |
|---|---|---|
| `BALANCED` | 5 미만 | 10 미만 |
| `SLIGHT` | 5 이상 10 미만 | 10 이상 20 미만 |
| `NOTABLE` | 10 이상 | 20 이상 |

3. 중앙값과 같은 방향이면서 균형 기준(5 또는 10) 이상인 회차를 센다. 전체의 절반을 넘지 않으면 `BALANCED`로 바꾼다.
4. 판정은 입력을 소수 둘째 자리로 반올림한 값들의 중앙값으로 한다. 응답의 `value`(소수 첫째 자리)로 반올림하기 **전**에 판정한다. 예: 각도 회차 값이 [4.99, 4.99, 5.00, 5.00]이면 중앙값 4.995라 `BALANCED`이고 응답 `value`는 5.0이다. [4.995, 4.995, 4.995]로 들어오면 받을 때 모두 5.00이 되어 중앙값 5.00, 세 회차 모두 기준 이상이므로 `SLIGHT`다.

## LLM 피드백

지금 구현된 내용이다. 다음 명세는 [10번](10-ai-feedback.md)에 있고, 10번을 구현하면 측정 수치는 LLM에 보내지 않는다.

- **보내는 것:** 종목, 전체 횟수, `BALANCED`가 아닌 항목의 이름·시점·값·단위·방향·횟수·판정. 사용자 정보는 보내지 않는다.
- **받는 것:** `summary` 1문장(200자 이하), `tips` 1~3개(각 200자 이하)의 JSON. 형식이 다르면 실패로 본다.
- **지시할 내용:** 받은 측정값만 설명한다. 없는 수치를 만들지 않는다. 근력 차이·골격 이상·질환을 원인으로 단정하지 않는다. 쉬운 한국어 존댓말로 쓴다.
- **기본 문장으로 대신하는 경우:** 시간 초과(15초), 호출 오류, 형식 오류
- 모든 항목이 균형이면 LLM을 부르지 않고 기본 문장을 쓴다.

## 테이블

**analyses**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| user_id | bigint FK → users.id | |
| exercise | varchar(20) | |
| rep_count | int | |
| analyzer_version | varchar(20) | |
| overall_level | varchar(20) | |
| feedback_source | varchar(20) | |
| feedback_summary | varchar(500) | |
| feedback_tips | jsonb | 문자열 배열 |
| pain_part | varchar(20) | null 가능 |
| pain_level | smallint | null 가능, 1~10 |
| pain_timing | varchar(20) | null 가능 |
| created_at | timestamptz | (user_id, created_at desc, id desc) 인덱스. 목록·캘린더 조회용 |

**analysis_measurements**

| 컬럼 | 타입 | 설명 |
|---|---|---|
| id | bigint PK | |
| analysis_id | bigint FK → analyses.id | (analysis_id, metric, phase) UNIQUE |
| metric | varchar(30) | |
| phase | varchar(20) | |
| median_value | numeric(7,3) | 부호 포함, 반올림하지 않은 중앙값. 짝수 개의 평균도 정확히 담긴다. 응답의 `value`는 생성과 상세 조회 모두 이 값에서 같은 방식으로 만든다 |
| level | varchar(20) | |
| affected_reps | int | |
| time_ms | int | |
| rep_values | jsonb | 받은 `reps` 그대로. 판정 기준이 바뀌면 다시 계산할 수 있다 |

## 구현 메모 (Spring Boot)

- **패키지:** `analysis/`. 판정은 DB나 LLM에 의존하지 않는 클래스(`ImbalanceEvaluator`)로 분리해 단위 테스트한다.
- **LLM:** `FeedbackGenerator` 인터페이스 뒤에 두어 제공사를 바꿀 수 있게 한다. API 키와 모델 이름은 환경 변수로 받는다.
- **트랜잭션:** LLM을 기다리는 동안 DB 연결을 잡지 않는다. 판정 → LLM 호출 → 저장 순서로 하고 저장만 트랜잭션으로 묶는다.
- **종목별 조합:** `exercise` enum에 허용하는 (항목, 시점) 조합을 두고 검증에 쓴다.

## 완료 확인

- [ ] 위 스쿼트 요청 예시를 보내면 피드백 문장을 뺀 나머지가 응답 예시와 같음
- [ ] 스쿼트에 `WRIST_HEIGHT_DIFF`를 보내거나 항목을 빼면 400
- [ ] 항목마다 `reps` 개수가 다르거나 1개 미만(빈 목록)이면 400
- [ ] 기준값 경계(5, 10, 20)에서 판정이 맞음
- [ ] LLM 키를 잘못 넣어도 201과 `TEMPLATE` 피드백이 나옴
- [ ] 모두 균형이면 LLM을 호출하지 않음
- [ ] `pain` 없이 보내도 201이고, `level`이 0이나 11이면 400
- [ ] `GET /analyses?from=2026-12-01&to=2026-12-31`로 한 달 기록이 최신순으로 나오고 `issues`에 균형 항목이 없음
- [ ] 다른 회원의 분석을 상세 조회하면 404
- [ ] 같은 `phase`인데 항목끼리 `timeMs`가 다르거나, `timeMs`가 중복되면 400
- [ ] 생성 응답과 상세 조회의 `value`, `level`, `timeMs`가 같음 (짝수 회차 포함)
- [ ] `from`만 보내면 400. 같은 `createdAt` 기록이 페이지 경계에서 빠지거나 겹치지 않음

## 프론트 수정 사항

`figma/` 코드를 이 명세에 맞추기 위해 프론트가 고칠 내용이다. 영상 읽기, 관절 추출, 관절선 표시, 업로드·웹캠 촬영, 통증 입력 화면은 그대로 쓴다.

### 1. 촬영: 영상 2개 → 1개 (`App.tsx`)
- [ ] `filmingViews`를 종목당 하나로 바꾼다. 스쿼트·데드리프트는 `rear`(뒷모습), 벤치프레스는 머리 쪽에서. `side`(옆모습)는 지운다.
- [ ] `Wizard`의 '두 각도의 영상' 단계와 안내 문구를 '운동 영상' 하나로 바꾼다. 결과 화면의 '각도별 결과' 버튼과 '두 각도 평균'도 지운다.
- [ ] 안내에 기준 자세를 넣는다. 스쿼트·데드리프트는 "바로 선 자세로 1~2초", 벤치프레스는 "바를 든 채 팔을 편 자세로 1~2초" 있다가 시작하고 1회 이상 반복.
- [ ] 업로드 영상은 분석 전에 첫 장면의 어깨에 '왼쪽'·'오른쪽'을 표시해 맞는지 확인받고, '반대예요'면 `mirrored: true`로 넘긴다(촬영 방향 참고). 웹캠 촬영은 묻지 않고 `false`.

### 2. 측정: 계산 부분 교체 (`pose-analysis.ts`)
- [x] `measurePose`·`measureImbalance`(5개 부위 굽힘 각도의 전체 평균) 대신 `prototype/measure.js`의 `analyzeSquat` → `toRequest`를 쓴다. 이유: 시험 영상에서 기존 방식은 대칭인 사람도 평균 4~5° 차이가 나고, 모은 손 때문에 팔꿈치 15°를 문제로 잡았다. 판정 기준도 없다.
- [ ] 호출 방법: `analyzeSquat(frames, { width, height, mirrored })`. `mirrored`는 위 '촬영 방향에 대해'의 좌우 반전 설명대로 정한다. `width`·`height`는 영상의 픽셀 크기다. `frames`는 **샘플링한 모든 프레임**의 `{ timeMs, landmarks, people }`이다. `landmarks`는 MediaPipe 화면 좌표 33개(`result.landmarks[0]`), 사람이 없으면 `null`, `people`은 인식된 사람 수다. 지금 `track()`은 인식에 성공한 프레임만 모으므로, 실패한 프레임도 `landmarks: null`로 넣어야 인식률을 계산할 수 있다.
- [ ] `toRequest(result.reps)`가 `exercise`, `analyzerVersion`, `measurements`를 채운 요청 본문을 돌려준다. 통증을 골랐으면 `pain`을 붙여 보낸다.
- [ ] 실패하면(`ok: false`) `problems` 문장을 기존 `PoseError` 안내 자리에 보여주고 API를 부르지 않는다. `warnings`는 결과와 함께 보여준다. 여러 사람과 옆모습도 `problems`로 나온다(분석 불가 조건 참고).
- [x] 데드리프트·벤치프레스 계산은 `frontend/src/imbalance.ts`에 있다.

### 3. 결과 화면 (`Result`)
- [ ] '평균 좌우 각도 차이'와 '부위 5개 막대'를 지우고, 응답의 `measurements`를 항목별로 보여준다: 항목 이름, `level`(균형 / 약간 치우침 / 뚜렷하게 치우침), `direction`(왼쪽 / 오른쪽), `value`와 단위.
- [ ] `feedback.summary`와 `tips`를 보여줄 자리를 추가한다. `source`가 `TEMPLATE`이어도 똑같이 보여준다.
- [ ] '좌우 차이가 관찰된 구간'은 `level`이 `BALANCED`가 아닌 항목의 `timeMs` 장면으로 바꾼다. 누르면 그 시점으로 영상을 옮긴다.
- [ ] `JointDiagram`(몸통 중심선에서 거리 %)은 지금 측정값과 맞지 않으므로 지우거나, 해당 항목의 선(어깨선, 골반선 등)을 강조하는 그림으로 바꾼다.
- [ ] 지난 기록을 열 때는 영상이 없으므로 영상 영역 없이 판정과 피드백만 보여준다.

### 4. 서버 연동
- [ ] 측정이 끝나면 `POST /analyses`를 부른다. 최대 15초 걸릴 수 있으니 진행 표시를 하고 버튼을 막는다. 종목은 `스쿼트` → `SQUAT`처럼 바꿔 보낸다.
- [ ] 통증 입력은 `pain`으로 보낸다. 부위 `허리` → `LOWER_BACK`, 시점 `운동 중` → `DURING`처럼 바꾼다.
- [ ] 마이페이지 '분석 기록'과 '좌우 비대칭 캘린더'는 `GET /analyses`로 불러온다. 캘린더의 '평균 각도 차이'는 `overallLevel`로 바꾼다.
- [ ] 결과 화면을 다시 열 때와 트레이너가 첨부된 결과를 볼 때는 `GET /analyses/{id}`를 쓴다.
- [ ] `demoReports`, `demoMoments` 같은 예시 데이터는 '영상 없이 결과 체험하기'에만 남긴다.
