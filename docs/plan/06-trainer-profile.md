# 계획 6. 트레이너 프로필 (파트 A)

명세: [06-trainer-profile.md](../api/06-trainer-profile.md), [00의 파일 저장](../api/00-common.md#파일-저장과-주소). [00-common.md](00-common.md)의 '파트 A' 항목을 함께 만든다.

## 1. DB: `V4__trainer_profile_fields.sql`

```sql
ALTER TABLE trainer_profiles
    ADD COLUMN photo_key varchar(255) UNIQUE,
    ADD COLUMN certification varchar(60),
    ADD COLUMN call_price int CHECK (call_price BETWEEN 1000 AND 1000000),
    ADD COLUMN feedback_price int CHECK (feedback_price BETWEEN 1000 AND 1000000),
    ADD COLUMN feedback_answer_limit int NOT NULL DEFAULT 3 CHECK (feedback_answer_limit BETWEEN 1 AND 20);
```

## 2. `media` 패키지

| 클래스 | 내용 |
|---|---|
| `MediaProperties` | `@ConfigurationProperties("app.media") record (Path dir, String urlSecret)`. 비밀키가 32바이트 미만이면 `IllegalArgumentException` |
| `public MediaStorage` | 로컬 디스크. 아래 메서드. 시작할 때 `dir/photos`, `dir/videos`를 만든다 |
| `public MediaUrls` | `public String photo(String photoKey)`: `null`이면 `null`, 아니면 `{PUBLIC_BASE_URL}/api/v1/media/photos/{photoKey}`. 기본 주소 끝의 `/`는 뗀다. 영상 주소는 파트 B에서 추가 |
| `public PhotoSanitizer` | `static Photo sanitize(byte[])`. 형식 확인과 메타데이터 제거. `record Photo(String extension, byte[] bytes)`. 사진이 아니면 `InvalidInput.field("file", "JPG, PNG, WebP 사진을 올려 주세요.")` |
| `PhotoMediaController` | `GET /media/photos/{photoKey}` |

```java
public final class MediaStorage {
    public void savePhoto(String key, byte[] bytes);   // dir/photos/{key}
    public void deletePhoto(String key);               // 없어도 오류가 아님. 실패하면 경고 로그만
    public Optional<Path> findPhoto(String key);       // 정규식에 맞고 파일이 있을 때만
}
```

- `photoKey`는 `UUID.randomUUID()`에서 `-`를 뺀 32자 + `.jpg`·`.png`·`.webp`. 정규식 `[0-9a-f]{32}\.(jpg|png|webp)`에 맞지 않으면 디스크를 보지 않고 404다(경로 조작 차단).
- 저장은 같은 폴더의 임시 파일에 쓴 뒤 `ATOMIC_MOVE`로 옮긴다. 실패하면 임시 파일을 지운다.
- 응답: `Content-Type`은 확장자로 정하고 `Cache-Control: public, max-age=31536000, immutable`.
- `SecurityConfig`: `GET`·`HEAD /media/**`를 `permitAll`.

### 사진 형식과 메타데이터

다시 인코딩하지 않고 파일 조각만 고른다. 구조가 깨졌거나 도중에 끝나면 400이다. 모든 길이는 남은 바이트 수와 비교한 뒤 읽는다.

| 형식 | 확인 | 남기는 것 |
|---|---|---|
| JPEG | `FF D8 FF`로 시작, SOF·SOS·EOI가 있음 | APP0, APP2 중 `ICC_PROFILE\0`, APP14, 영상 조각(DQT·DHT·SOF·DRI·SOS와 압축 데이터). 그 밖의 APPn과 COM은 뺀다. EOI 뒤의 데이터도 뺀다 |
| PNG | 8바이트 시그니처, 첫 조각이 `IHDR`, `IDAT`·`IEND`가 있음 | `IHDR PLTE IDAT IEND tRNS gAMA cHRM sRGB iCCP sBIT bKGD pHYs acTL fcTL fdAT`. IEND 뒤는 뺀다. 조각의 CRC는 그대로 복사한다 |
| WebP | `RIFF`+크기+`WEBP`, `VP8 `·`VP8L`·`ANMF` 중 하나가 있음 | `EXIF`, `XMP `와 알 수 없는 조각을 뺀다. `VP8X`의 EXIF(0x08)·XMP(0x04) 표시를 끄고 RIFF 크기를 다시 쓴다. 남기는 조각: `VP8X VP8 VP8L ALPH ANIM ANMF ICCP` |

- JPEG의 회전: EXIF(APP1 `Exif\0\0`)의 IFD0에서 태그 `0x0112`를 읽는다. 값이 2~8이면 **회전 태그 하나만 든** APP1을 새로 만들어 SOI(와 APP0) 뒤에 넣는다. EXIF를 읽지 못하면 회전이 없는 것으로 본다.
- 여러 SOS가 있는 프로그레시브 JPEG를 지원한다. 압축 데이터 안의 `FF 00`과 `FF D0`~`D7`은 표식이 아니다.

## 3. `trainer` 패키지

| 클래스 | 바뀌는 것 |
|---|---|
| `TrainerProfile` | 새 칸 5개. `void update(TrainerProfileRequest)`, `void setPhotoKey(String)` |
| `TrainerRepository` | `findForUpdate(long userId)`: `@Lock(PESSIMISTIC_WRITE)`, `select p from TrainerProfile p where p.userId = :userId`(user를 join하지 않는다). `findPage`에 `Integer maxCallPrice` 조건 `(:maxCallPrice is null or p.callPrice <= :maxCallPrice)` |
| `TrainerResponse` | 필드 순서: `id, name, photoUrl, bio, certification, specialties, callStatus, callPrice, callMinutes, feedbackPrice, feedbackAnswerLimit`. `callMinutes`는 상수 15 |
| `MyTrainerResponse` | 위 필드 전부 + 마지막에 `boolean available`. 중첩하지 않고 펼친다 |
| `TrainerProfileRequest` | 아래 검사 |
| `TrainerService` | `me`, `update`, `changePhoto`, `deletePhoto`. **프로필을 바꾸는 모든 메서드(기존 `updateAvailability` 포함)는 `findForUpdate`로 잠근 뒤 바꾼다.** 잠그지 않으면 동시에 저장할 때 통화 받기나 사진이 예전 값으로 되돌아간다 |
| `TrainerController` | 아래 API |

### `GET /trainers`의 `maxCallPrice`

`Integer`. 숫자가 아니면 400, 1 미만이면 `InvalidInput.field("maxCallPrice", "가격은 1 이상이어야 합니다.")`.

### `GET /trainers/me`, `PUT /trainers/me`

`SecurityConfig`: `/trainers/me`, `/trainers/me/**`는 모든 메서드 `hasRole(TRAINER)`. 기존 availability 규칙은 여기에 합친다. 회원은 `GET`도 403이다.

| 필드 | 검사 | 문구 |
|---|---|---|
| `bio` | `strip()` 뒤 1~500자, NUL 없음 | "소개는 1~500자로 입력해 주세요." |
| `certification` | `strip()` 뒤 비면 `null`, 60자 이하, NUL 없음 | "자격은 60자 이하로 입력해 주세요." |
| `specialties` | `null` 아님, 1개 이상, `null` 원소·중복 없음 | "전문 종목을 1개 이상, 중복 없이 선택해 주세요." |
| `callPrice`, `feedbackPrice` | `null` 또는 1000~1000000 엄격한 정수 | "가격은 1,000원 이상 1,000,000원 이하여야 합니다." |
| `feedbackAnswerLimit` | 필수, 1~20 엄격한 정수 | "답변 횟수는 1~20회여야 합니다." |

여러 필드가 틀리면 `fieldErrors`에 모두 넣는다. 없는 선택 필드는 `null`로 저장한다. 응답 200은 `MyTrainerResponse`.

### `PUT /trainers/me/photo` (`@RequestParam("file") MultipartFile`)

1. 파일이 비었으면 400(`file`). 5MB(5×1024×1024) 초과면 413 `FILE_TOO_LARGE`, "사진은 5MB 이하여야 합니다."
2. `PhotoSanitizer.sanitize` → 새 키 → `savePhoto`
3. 트랜잭션: 프로필을 잠그고 이전 키를 기억한 뒤 새 키로 바꾼다. 실패하면 새 파일을 지우고 예외를 다시 던진다.
4. 커밋 뒤 이전 파일을 지운다. 응답 `{ "photoUrl": "..." }`

파일을 다루는 동안 DB 연결을 잡지 않도록 `TransactionTemplate`을 쓰고, 클래스의 `readOnly` 트랜잭션도 걸리지 않게 `@Transactional(propagation = NOT_SUPPORTED)`를 붙인다.

### `DELETE /trainers/me/photo`

트랜잭션으로 키를 `null`로 바꾸고 커밋 뒤 파일을 지운다. 사진이 없어도 204.

## 4. 테스트

`media/PhotoSanitizerTest` (단위. 사진 바이트는 테스트에서 만든다)
- `removesJpegMetadataButKeepsOrientation`, `keepsProgressiveJpegScansAndDropsTrailingData`, `removesPngTextAndExif`, `removesWebpExifAndXmp`
- `rejectsNonImagesAndTruncatedFiles`: 텍스트, GIF, 빈 배열, 헤더만 있는 파일, 길이 칸이 파일보다 큰 파일
- 결과 JPEG·PNG는 `ImageIO.read`로 열리고 픽셀이 원본과 같아야 한다

`trainer/TrainerProfileIntegrationTest`
- `savedProfileAppearsInListAndDetail`: 필드 전체를 JSON으로 비교
- `rejectsInvalidProfileFields`: 999, 1000001, 답변 0·21, 빈 `bio`, 501자, 중복·빈 종목, `"18000"`, `18000.0`, NUL
- `acceptsNullPricesAndBlankCertification`, `filtersByMaxCallPriceAndSkipsUnpriced`
- `membersCannotUseMyProfile`: GET·PUT·사진 PUT·DELETE 모두 403
- `profileUpdateKeepsAvailabilityAndPhoto`
- `photoIsPublicAndGetsANewUrlOnEveryChange`: 토큰 없이 200, 이전 주소 404, 이전 파일 삭제
- `rejectsDisguisedAndOversizedPhotos`: `.jpg` 이름의 텍스트 400, 5MB+1바이트 413, 파일 없음 400, JSON 본문 400
- `deletingPhotoIsIdempotent`, `unknownOrUnsafePhotoKeysReturn404`

## 체크리스트

- [x] V4 적용, 기존 데이터는 답변 횟수 3
- [x] 목록·상세·내 프로필의 필드와 순서가 명세와 같음
- [x] 프로필을 저장하면 목록과 상세에 바로 반영됨
- [x] 가격 999원, 답변 횟수 0·21은 400
- [x] 가격 `null` 저장 가능, `maxCallPrice`에서 빠짐
- [x] 회원이 `/trainers/me`를 부르면 403
- [x] 이름만 `.jpg`인 파일은 400, 5MB 초과는 413
- [x] 위치 정보 등 메타데이터 제거, 회전 유지
- [x] 사진을 바꾸면 새 주소, 토큰 없이 열림, 이전 파일 삭제
- [x] 동시에 프로필·통화 받기·사진을 바꿔도 서로 덮어쓰지 않음
- [x] 전체 테스트 통과
