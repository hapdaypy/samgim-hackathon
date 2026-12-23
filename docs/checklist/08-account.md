# 08 계정: 인증번호·가입·카카오·재설정

기반([00](00-foundation.md)) 다음에 한다. 탈퇴는 [따로](08-withdraw.md) 있다.

## POST /auth/email-codes
- [x] A-01 204이고 6자리(앞자리 0 포함) 번호를 커밋한 뒤 메일로 보냄. DB에는 HMAC만 있음 → EmailCodeIntegrationTest#sendsSixDigitCodeAndStoresOnlyItsHmac
- [x] A-02 이메일 형식, 255자, `purpose` 누락·모르는 값은 400. 공백·대문자는 정규화 → EmailCodeIntegrationTest#validatesAndNormalizesInput
- [x] A-03 `PASSWORD_RESET`, `WITHDRAW`는 없는 이메일이어도 204이고 메일이 가지 않음 → EmailCodeIntegrationTest#unknownEmailGetsNoMailForResetAndWithdraw
- [x] A-04 관리자 이메일은 세 용도 모두 204이고 메일이 가지 않음 → EmailCodeIntegrationTest#adminsGetNoMail
- [x] A-05 가입한 이메일의 `SIGNUP`은 메일을 보냄(카카오 연결에 필요) → EmailCodeIntegrationTest#registeredEmailStillGetsSignupMail
- [x] A-06 60초 안 재요청은 429. 용도가 달라도 합쳐서 셈 → EmailCodeIntegrationTest#limitsResendAcrossPurposes
- [x] A-07 1시간에 5번까지 되고 6번째는 429 → EmailCodeIntegrationTest#allowsFivePerHourPerEmail
- [x] A-08 같은 IP에서 1시간에 20번까지 되고 21번째는 429 → EmailCodeIntegrationTest#allowsTwentyPerHourPerIp
- [x] A-09 없는 이메일도 있는 이메일과 같은 때에 429가 남 → EmailCodeIntegrationTest#unknownEmailGetsNoMailForResetAndWithdraw
- [x] A-10 같은 이메일로 동시에 두 번 요청하면 하나만 성공 → EmailCodeIntegrationTest#concurrentRequestsForOneEmailSendOnce
- [x] A-11 새로 보내면 같은 이메일·용도의 이전 번호는 못 씀. 다른 용도의 번호는 그대로임 → EmailCodeIntegrationTest#newCodeReplacesOnlyTheSamePurpose
- [x] A-12 메일 발송이 실패해도 204이고 로그에 번호·이메일 본문이 남지 않음 → EmailCodeIntegrationTest#mailFailureIsHiddenAndNotLogged

## POST /auth/email-codes/verify
- [x] A-20 200이고 `verificationToken`은 30분 유효. DB에는 해시만 있음 → EmailCodeIntegrationTest#verificationReturnsTokenAndAccountSummary
- [x] A-21 `account`: 없으면 `null`, 있으면 `role`, `hasPassword`, `kakaoLinked` → EmailCodeIntegrationTest#verificationReturnsTokenAndAccountSummary
- [x] A-22 틀림, 5분 지남, 보낸 적 없음, 다른 용도, 이미 확인한 번호는 모두 400 `INVALID_CODE` → EmailCodeIntegrationTest#rejectsWrongExpiredUnsentOtherPurposeAndReusedCodes
- [x] A-23 5번 틀리면 맞는 번호도 400. 틀린 횟수는 오류 응답에도 저장됨. 4번 틀린 뒤 맞으면 성공 → EmailCodeIntegrationTest#fiveWrongAttemptsBlockTheCode
- [x] A-24 틀린 번호를 동시에 보내도 5번을 넘겨 시도할 수 없음 → EmailCodeIntegrationTest#concurrentGuessesCannotExceedFive
- [x] A-25 같은 맞는 번호를 동시에 보내면 하나만 성공 → EmailCodeIntegrationTest#concurrentCorrectCodeSucceedsOnce
- [x] A-26 번호 형식이 6자리 숫자가 아니면 400(횟수에 세지 않음) → EmailCodeIntegrationTest#malformedCodesAreNotCounted

## POST /auth/signup
- [x] A-30 201 로그인 응답. 회원 가입과 약관 기록이 저장되고 받은 토큰으로 바로 API를 쓸 수 있음 → SignupIntegrationTest#memberSignupStoresAccountAndAgreementsAndLogsIn
- [x] A-31 트레이너로 가입하면 프로필이 `PENDING`, 통화 받기 꺼짐, 무작위 10자리 신청 코드로 만들어짐 → SignupIntegrationTest#trainerSignupCreatesPendingProfile
- [x] A-32 비밀번호 7자 400, 8자 가능, 72바이트 가능, 73바이트(한글 포함) 400 → SignupIntegrationTest#checksPasswordLength
- [x] A-33 이름은 공백을 빼고 1~50자. 공백뿐이거나 51자면 400 → SignupIntegrationTest#checksNameRoleAndAgreements
- [x] A-34 `role`이 없거나 `ADMIN`이면 400 → SignupIntegrationTest#checksNameRoleAndAgreements
- [x] A-35 약관 버전이 다르거나 없음, `over14`가 `false`이거나 없음, `agreements` 자체가 없으면 400 → SignupIntegrationTest#checksNameRoleAndAgreements
- [x] A-36 토큰이 틀림, 30분 지남, 이미 씀, 다른 용도면 400 `INVALID_VERIFICATION` → SignupIntegrationTest#rejectsWrongExpiredUsedAndOtherPurposeTokens
- [x] A-37 가입한 이메일이면 409 `EMAIL_ALREADY_USED`. 역할과 로그인 수단이 달라도 같음. 실패해도 토큰은 쓰이지 않음 → SignupIntegrationTest#registeredEmailConflictsAndKeepsTheToken
- [x] A-38 같은 이메일로 동시에 가입하면 하나만 201이고 나머지는 409(또는 토큰이 이미 쓰여 400). 계정은 하나 → SignupIntegrationTest#concurrentSignupsCreateOneAccount
- [x] A-39 차단된 이메일은 403 `ACCOUNT_SUSPENDED`. 사유는 넣지 않음. 차단 기한이 지났으면 가입됨 → SignupIntegrationTest#bannedEmailCannotSignUpUntilTheBanExpires

## 로그인 실패 제한
- [x] A-40 같은 이메일+IP 10번 틀린 뒤에는 맞는 비밀번호도 429 → AccountRecoveryIntegrationTest#tenFailuresBlockEvenTheRightPasswordButNotKakaoOrReset
- [x] A-41 같은 이메일로 IP를 바꿔 30번, 같은 IP에서 이메일을 바꿔 50번 → AccountRecoveryIntegrationTest#countsPerEmailAcrossIpsAndPerIpAcrossUnknownEmails
- [x] A-42 첫 실패부터 15분이 지나면 풀림. 실패를 더 해도 늘어나지 않음(시계를 바꿔 확인) → LoginAttemptsTest#windowStartsAtTheFirstFailureAndIsNotExtended
- [x] A-43 로그인, 카카오 연결, 탈퇴, 관리자 로그인의 실패를 합쳐서 셈 → WithdrawAuthIntegrationTest#passwordFailuresAreCountedAcrossAllFourPaths
- [x] A-44 막힌 동안에도 카카오 로그인과 비밀번호 재설정으로 들어올 수 있음 → AccountRecoveryIntegrationTest#tenFailuresBlockEvenTheRightPasswordButNotKakaoOrReset
- [x] A-45 없는 이메일의 실패도 셈 → AccountRecoveryIntegrationTest#countsPerEmailAcrossIpsAndPerIpAcrossUnknownEmails
- [x] A-46 메모리가 끝없이 늘지 않게 지난 기록을 지움 → LoginAttemptsTest#purgeRemovesOnlyExpiredRecords
- [x] A-47 기본 설정에서 클라이언트가 붙인 `X-Forwarded-For`로 IP 제한을 피할 수 없음 → AccountRecoveryIntegrationTest#forwardedForCannotEvadeTheIpLimit

## POST /auth/kakao
- [x] A-50 허용 목록에 없는 `redirectUri`는 400이고 카카오를 부르지 않음 → KakaoIntegrationTest#rejectsUnlistedRedirectUriWithoutCallingKakao
- [x] A-51 연결된 계정이 있으면 `LOGGED_IN`과 `session`, 나머지는 `null` → KakaoIntegrationTest#sendsKeysToKakaoAndLogsInLinkedAccount
- [x] A-52 인증된 이메일의 계정이 있으면 `LINK_REQUIRED` → KakaoIntegrationTest#asksToLinkWhenTheVerifiedEmailHasAnAccount
- [x] A-53 없으면 `SIGNUP_REQUIRED`. 이메일이 없으면 `email`이 `null`, 닉네임이 없으면 `name`이 `null` → KakaoIntegrationTest#asksToSignUpWithOrWithoutEmailAndNickname
- [x] A-54 `is_email_valid`, `is_email_verified` 중 하나라도 `false`거나 없으면 이메일이 없는 것으로 봄. 기존 계정과 같아도 `LINK_REQUIRED`가 아님 → KakaoIntegrationTest#unverifiedEmailIsTreatedAsMissing
- [x] A-55 인가 코드 오류는 400 `KAKAO_LOGIN_FAILED`, 5초 시간 초과·연결 실패·카카오 5xx는 503 `KAKAO_UNAVAILABLE` → KakaoIntegrationTest#mapsKakaoFailures, UnconfiguredAccountTest#unreachableKakaoIsUnavailable
- [x] A-56 연결됐거나 연결할 계정의 역할이 다르면 409 `ROLE_MISMATCH` → KakaoIntegrationTest#roleMismatchForLinkedOrLinkableAccount
- [x] A-57 정지된 연결 계정은 403이고 세션이 없음 → KakaoIntegrationTest#suspendedLinkedAccountGetsNoSession
- [x] A-58 차단된 카카오 회원번호나 이메일은 403(연결된 계정이 없을 때) → KakaoIntegrationTest#bannedKakaoOrEmailIsRefusedWithoutALinkedAccount
- [x] A-59 카카오 이메일이 관리자 계정이면 연결·로그인이 되지 않음 → KakaoIntegrationTest#adminEmailIsNeverLinkedOrLoggedIn
- [x] A-60 카카오를 기다리는 동안 DB 연결과 트랜잭션을 잡지 않음 → KakaoIntegrationTest#holdsNoDatabaseConnectionWhileWaitingForKakao
- [x] A-61 닉네임이 50자를 넘어도 오류가 나지 않음 → KakaoIntegrationTest#asksToSignUpWithOrWithoutEmailAndNickname

## POST /auth/kakao/signup
- [x] A-70 201이고 `hasPassword: false`, `kakaoLinked: true` → KakaoIntegrationTest#signsUpWithKakaoEmail
- [x] A-71 카카오 이메일이 `null`이었으면 `verificationToken` 필수, 있었으면 보내면 400 → KakaoIntegrationTest#signsUpWithKakaoEmail, KakaoIntegrationTest#signsUpWithoutKakaoEmailByVerifying
- [x] A-72 티켓이 틀림·30분 지남·이미 씀은 400 `INVALID_KAKAO_TICKET` → KakaoIntegrationTest#rejectsWrongExpiredTickets, KakaoIntegrationTest#signsUpWithKakaoEmail
- [x] A-73 가입한 이메일이면 409 `EMAIL_ALREADY_USED`이고 티켓은 남아 연결에 쓸 수 있음 → KakaoIntegrationTest#usedEmailKeepsTheTicketForLinking
- [x] A-74 같은 카카오로 동시에 가입하면 하나만 성공하고 나머지는 409 `KAKAO_ALREADY_LINKED` 또는 티켓 오류 → KakaoIntegrationTest#concurrentKakaoSignupsCreateOneAccount
- [x] A-75 연결 끊기를 한 번이라도 시도한 작업이 남아 있으면 503이고 `next_attempt_at`이 지금이 됨. 시도 전이면 작업을 지우고 가입됨 → KakaoIntegrationTest#pendingUnlinkBlocksSignupAndLinkUntilDone
- [x] A-76 차단된 카카오·이메일은 403 → KakaoIntegrationTest#bannedKakaoOrEmailCannotSignUp

## POST /auth/kakao/link
- [x] A-80 비밀번호로, 인증 토큰(`SIGNUP`)으로 각각 연결됨. 연결 뒤 이메일·카카오 로그인이 같은 계정 → KakaoIntegrationTest#linksByPasswordOrVerificationToTheSameAccount
- [x] A-81 둘 다 보내거나 둘 다 없으면 400 → KakaoIntegrationTest#linkNeedsExactlyOneProofMatchingTheTicket
- [x] A-82 카카오 이메일이 `null`이면 `verificationToken` 필수이고 비밀번호만 보내면 400 → KakaoIntegrationTest#linkNeedsExactlyOneProofMatchingTheTicket
- [x] A-83 두 이메일이 다르면 400 `INVALID_VERIFICATION` → KakaoIntegrationTest#linkNeedsExactlyOneProofMatchingTheTicket
- [x] A-84 비밀번호가 틀리거나 계정이 없거나 비밀번호가 없는 계정이면 401이고 실패 횟수에 셈. 티켓은 남음 → KakaoIntegrationTest#wrongPasswordMissingAccountAndPasswordlessAccountFailAndCount
- [x] A-85 그 계정에 다른 카카오가 있거나 이 카카오가 다른 계정에 있으면 409 `KAKAO_ALREADY_LINKED` → KakaoIntegrationTest#refusesSecondKakaoOrKakaoUsedElsewhere
- [x] A-86 역할이 다르면 409, 정지 계정이면 403(둘 다 확인을 통과한 뒤에만) → KakaoIntegrationTest#roleAndSuspensionAreCheckedOnlyAfterProof
- [x] A-87 관리자 계정에는 연결할 수 없음 → KakaoIntegrationTest#adminEmailIsNeverLinkedOrLoggedIn
- [x] A-88 연결 끊기 작업이 남아 있을 때 A-75와 같음 → KakaoIntegrationTest#pendingUnlinkBlocksSignupAndLinkUntilDone

## POST /auth/password-reset
- [x] A-90 200 로그인 응답. 기존 세션은 모두 지워지고 새 세션만 남음. WebSocket이 끊김 → AccountRecoveryIntegrationTest#resetEndsOtherSessionsAndLogsInThisDevice
- [x] A-91 카카오로만 가입한 계정도 비밀번호가 생기고 이메일 로그인이 됨 → AccountRecoveryIntegrationTest#kakaoOnlyAccountGetsAPassword
- [x] A-92 토큰이 틀림·만료·이미 씀·`SIGNUP`용이면 400 `INVALID_VERIFICATION` → AccountRecoveryIntegrationTest#resetRejectsBadTokensAndShortPasswords
- [x] A-93 정지 계정은 403이고 비밀번호가 바뀌지 않음 → AccountRecoveryIntegrationTest#suspendedAccountKeepsItsPassword
- [x] A-94 관리자 이메일의 토큰이 DB에 있어도 실패하고 세션이 없음 → AccountRecoveryIntegrationTest#adminTokenCannotReset
- [x] A-95 재설정과 옛 비밀번호 로그인이 겹쳐도 옛 비밀번호로 만든 세션이 남지 않음 → AccountRecoveryIntegrationTest#loginThatPassedTheCheckBeforeAResetMakesNoSession, AccountRecoveryIntegrationTest#overlappingResetAndOldPasswordLoginLeaveOnlyTheResetSession
- [x] A-96 새 비밀번호 조건은 A-32와 같음 → AccountRecoveryIntegrationTest#resetRejectsBadTokensAndShortPasswords

## 뒤처리와 정리
- [x] A-100 `KAKAO_UNLINK`: 성공하면 행을 지움. 이미 끊긴 연결도 성공. 실패하면 `attempts`가 늘고 나중에 다시 함 → CleanupIntegrationTest#unlinksKakaoAndRetriesFailures
- [x] A-101 그 카카오의 계정이 다시 생겼으면 끊지 않음 → CleanupIntegrationTest#keepsTheLinkWhenTheAccountExistsAgain
- [x] A-102 `running_until`이 남아 있으면 두 번 실행하지 않고, 지나면 다시 실행함 → CleanupIntegrationTest#doesNotRunTwiceWhileRunning
- [x] A-103 `MEDIA_DELETE`: 파일을 지우고 행을 지움. 파일이 없어도 성공 → CleanupIntegrationTest#deletesMediaFilesAndKeepsFailedJobs
- [x] A-104 `FORM_DELETE`는 서버가 실행하지 않음 → CleanupIntegrationTest#leavesFormDeletionToStaffAndRequiresATransaction
- [x] A-105 만료된 세션, 갱신 토큰, 인증 기록, 티켓을 하루에 한 번 지우고 유효한 것은 남김 → CleanupIntegrationTest#purgesExpiredSessionsTokensVerificationsAndTickets
- [x] A-106 카카오·메일 설정이 없어도 서버가 뜸. 카카오 API는 503, `AUTH_CODE_SECRET`·`BAN_HASH_SECRET`이 32바이트보다 짧으면 서버가 뜨지 않음 → UnconfiguredAccountTest#startsWithoutKakaoAndMailSettings, UnconfiguredAccountTest#shortSecretsStopStartup
- [x] A-107 비밀번호, 번호, 토큰, 카카오 코드가 로그에 없음 → KakaoIntegrationTest#secretsAreNotLogged
