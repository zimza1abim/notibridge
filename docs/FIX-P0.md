# NotiBridge P0 6건 수정 보고

- 브랜치: `feat/notibridge` (기준 커밋 `32a19b7`)
- 근거 문서: `docs/REVIEW-2026-12-07.md` §1 (P0)
- 최종 검증:
  - `./gradlew :core:test --rerun` — **40/40 통과** (실패 0, 오류 0, 건너뜀 0)
  - `./gradlew :app:assembleDebug :app:testDebugUnitTest --rerun` — **빌드 성공, 19/19 통과** (실패 0, 오류 0, 건너뜀 0)
  - 전체 **59/59 통과** (기존 테스트 수정 없음, 회귀 테스트 18건 추가)

---

## P0-1. 온보딩을 끝내도 알림이 전송되지 않음 (`3b86e85`)

- **무엇을 바꿨나**
  - `storage/Db.kt`: `BridgeDao.attachDefaultDestination(destinationId)` 추가 — `TRIM(destinationId) = ''`인 규칙의 대상 웹훅을 일괄 연결.
  - `ui/ManageScreens.kt`: `saveDestination()`이 웹훅 저장 직후 `dao.attachDefaultDestination(destId)`를 호출해 온보딩 2단계에서 빈 `destinationId`로 생성된 규칙을 채우도록 수정.
  - `pipeline/Pipeline.kt`: 규칙의 `destinationId`가 비어 있을 때 활성 기본 웹훅(없으면 첫 번째 웹훅)으로 해석하는 폴백 추가.
  - `ui/PrimaryScreens.kt`, `res/values/strings.xml`: `HomeScreen`에서 `observeRules()`를 구독하고 `hasMissingWebhook(rules, destinations)`로 "활성 규칙은 있으나 연결 가능한 웹훅이 없는 상태"를 오류 문구·부제로 표시하고 노란 정상 강조를 해제.
- **어떤 테스트로 고정했나** (`app/src/test/java/app/notibridge/OnboardingDeliveryTest.kt`)
  - `onboardingAppBeforeWebhookDeliversNotifications`: 온보딩 순서(2단계 `toggleApp` → 3단계 `saveDestination`) 직후 실제 알림이 MockWebServer로 1건 POST되는지 검증, 전후 `hasMissingWebhook` 상태 전환 확인.
  - `blankRuleDestinationFallsBackToDefaultDestinationInPipeline`: DB에 `destinationId == ""`인 규칙이 있어도 기본 웹훅으로 전달되는지 검증.
  - `homeMissingWebhookFlagReflectsActiveRulesWithoutDestination`: 규칙/웹훅 조합별 `hasMissingWebhook` 판정 검증.
- **기기에서만 확인 가능한 것**
  - 실제 온보딩 1→2→3단계 UI 흐름을 손으로 통과한 뒤 외부 앱(SMS·메신저) 알림이 실제 웹훅에 도달하는지, 그리고 웹훅 미설정 시 홈 화면에 오류 문구가 정상 렌더링되는지.

---

## P0-2. 헤더나 URL 입력값 때문에 앱이 크래시함 (`ca95b88`)

- **무엇을 바꿨나**
  - `delivery/WebhookRequests.kt`: `parseHttpsUrl()`(`toHttpUrlOrNull()` + HTTPS·호스트 필수), `isValidHeaderName()`, `isValidHeader()`(`Headers.Builder().add()` + 콜론 `:` 차단), `firstInvalidHeader()` 추가.
  - `delivery/Webhook.kt`: `WebhookClient.send()`에서 URL 파싱, `Request.Builder`·헤더 조립, `OkHttpClient` 빌더 전체를 예외 처리해 설정 오류는 HTTP 400 / `errorClass = "config"`(`Backoff.classify` → `DEAD`)로 반환.
  - `ui/ManageScreens.kt`, `res/values/strings.xml`: `validateDestinationInput()`을 추가해 `WebhookEditor`의 저장(`onPrimary`)과 `Send test`(`onTest`) 전에 URL·헤더를 검증. `onTest`와 `testDestination()`에 예외 방어(`CancellationException` 제외)를 넣어 테스트 경로가 프로세스를 죽이지 않게 차단.
- **어떤 테스트로 고정했나**
  - `app/src/test/java/app/notibridge/WebhookClientTest.kt`: `invalidUrlAndInvalidHeadersReturnConfigErrorWithoutThrowing`, `validationHelpersRejectMalformedUrlsAndHeaders` — 호스트 없는 `https://`, 공백·콜론 헤더 이름, 한글(비ASCII) 헤더 값이 예외 없이 `400/config`로 처리되는지 검증.
  - `app/src/test/java/app/notibridge/InvalidWebhookConfigTest.kt`: `validateDestinationInputRejectsBadUrlAndHeadersAtSaveTime`, `delivererMarksInvalidHeaderAsDeadConfigAndTestDestinationDoesNotCrash` — 저장 전 검증과 백그라운드 `Deliverer.run()`의 `DEAD/config` 종료 및 `testDestination()` 무크래시 검증.
- **기기에서만 확인 가능한 것**
  - 웹훅 편집 화면에서 잘못된 URL·한글 키·공백 헤더를 입력하고 `Send test` / `Save`를 눌렀을 때 안내 문구와 햅틱 피드백이 표시되고 앱이 종료되지 않는지.

---

## P0-3. 여러 규칙이 매칭되면 OTP 마스킹과 본문 제외가 무시됨 (`10f77bb`)

- **무엇을 바꿨나**
  - `storage/Db.kt`, `NotiBridgeApp.kt`, `app/schemas/app.notibridge.storage.AppDb/2.json`: `DeliveryEntity`에 `bodyCipher`, `masked`, `truncated` 컬럼 추가(Room v2, `MIGRATION_1_2` 등록). `BridgeDao.forgetBodies()`를 트랜잭션으로 변경해 보존 기간 만료 시 `event.bodyCipher`와 `delivery.bodyCipher`를 함께 파기.
  - `pipeline/Pipeline.kt`: 매칭된 각 규칙의 `Evaluated` 결과를 delivery별로 개별 암호화 저장(본문 제외·빈 본문은 빈 `ByteArray(0)`으로 `null`과 구분).
  - `delivery/Deliverer.kt`: `buildBody()`가 delivery별 `bodyCipher`·`masked`·`truncated`를 우선 사용하도록 수정(v1 마이그레이션·요약 delivery 등 `bodyCipher == null`인 경우만 `event`로 폴백).
- **어떤 테스트로 고정했나** (`app/src/test/java/app/notibridge/MultiRuleBodyPolicyTest.kt`)
  - `multipleMatchingRulesApplyIndependentOtpMaskingAndBodyExclusion`: 우선순위 상 PASS + 중 MASK + 하 본문 제외 규칙이 동시 매칭될 때 각 웹훅이 원문 / `[OTP]` 마스킹(`flags.masked = true`) / 빈 문자열을 독립적으로 수신하고 `forgetBodies()` 후 delivery 본문도 삭제되는지 검증.
  - `higherPriorityMaskRuleDoesNotEraseBodyForLowerPriorityPassRule`: 우선순위 상 MASK + 하 PASS 역순에서도 하위 규칙이 원문 OTP를 정상 수신하는지 검증.
- **기기에서만 확인 가능한 것**
  - 기존 v1 DB가 설치된 기기에서 v2 APK로 업그레이드할 때 `MIGRATION_1_2`가 데이터 손실 없이 실행되고 기존 이력·새 다중 규칙 전송이 정상 동작하는지.

---

## P0-4. 전송 스케줄러가 실행 중인 전송을 취소해서 중복 전송이 생김 (`469a485`)

- **무엇을 바꿨나**
  - `delivery/Webhook.kt`: `DrainScheduler`에서 `ExistingWorkPolicy.REPLACE` 전면 제거. 진행 중(`activeDrains > 0`)에 들어온 즉시 요청은 `pendingImmediate` 플래그로 기록해 실행 중인 drain이 끝나기 전 추가 루프로 처리. WorkManager는 일반 `enqueue`에 `KEEP`, 종료 직전 후속 예약에 `APPEND_OR_REPLACE`를 사용하고 즉시(`notibridge-drain`)·지연(`notibridge-drain-delayed`) 큐를 분리. `WebhookClient.sendSuspend()`를 `suspendCancellableCoroutine` + `call.cancel()`로 구현해 코루틴 취소를 OkHttp 호출까지 전달.
  - `delivery/Deliverer.kt`, `ui/ManageScreens.kt`: `Deliverer.run()`에 `Mutex`와 후속 재실행 루프를 도입하고, `sendOne()`이 `sendSuspend()`를 호출한 뒤 응답 기록(`insertAttempt`·상태 갱신)을 `withContext(NonCancellable)`로 감싸 응답 직후 취소에 의한 `SENDING` 잔류 방지. `DeliveryWorker.doWork()`에서 `CancellationException`을 삼키지 않고 재전파. `testDestination()`도 `sendSuspend()` 사용.
- **어떤 테스트로 고정했나** (`app/src/test/java/app/notibridge/DrainSchedulerAndCancellationTest.kt`)
  - `enqueueDuringInFlightDeliveryDoesNotCancelOrDuplicate`: 첫 번째 HTTP 전송이 서버에 머무는 동안 두 번째 알림을 `Pipeline.onPosted`로 유입시켰을 때 두 건 모두 정확히 1회씩 전송되고 `SENT`(attempt=1)로 마감되는지 검증.
  - `workManagerEnqueueDoesNotCancelExistingUniqueWork`: `WorkManagerTestInitHelper`로 중복 `enqueue(0)` 호출 시 기존 작업이 `CANCELLED`되지 않는지 검증.
  - `sendSuspendCancelsUnderlyingHttpCallPromptly`: 느린 서버 응답 중 코루틴을 취소하면 타임아웃(10초)을 기다리지 않고 즉시 `CancellationException`으로 중단되는지 검증.
- **기기에서만 확인 가능한 것**
  - Doze·네트워크 전환·연속 알림 폭주 환경에서 실제 WorkManager expedited/백그라운드 워커가 중복 전송 없이 순차 마감되는지.

---

## P0-5. 정규식 타임아웃 구현 때문에 스레드와 CPU가 새어나감 (`a41dbab`)

- **무엇을 바꿨나**
  - `core/SafeRegex.kt`: 호출마다 `Thread`를 생성·방치하던 `runBounded` 제거. `charAt`에서 주기적으로 데드라인을 검사해 초과 시 `RegexTimeoutException`으로 즉시 중단하는 `BoundedCharSequence` 래퍼 도입(호출 스레드 실행, 스레드 누수 0). 컴파일된 `Pattern`을 최대 128개 스레드 안전 LRU 캐시에 보관. 저장 전 검사용 `SafeRegex.validate()`(최대 길이 512, 문법, 중첩 수량자 검사) 추가.
  - `ui/ManageScreens.kt`, `res/values/strings.xml`: `RuleEditScreen` 저장 시 `REGEX`/`NOT_REGEX` 조건을 `SafeRegex.validate()`로 검증해 잘못되거나 위험한 패턴 저장 차단.
- **어떤 테스트로 고정했나** (`core/src/test/kotlin/app/notibridge/core/SafeRegexTest.kt`)
  - `catastrophicPatternAbortsOnCallerThreadWithoutLeakingThreads`: 폭주 백트래킹 패턴 `(a|aa){1,40}b` 5회 반복 실행 시 모두 `GAVE_UP`으로 데드라인 내 중단되고 `notibridge-regex` 스레드가 0개인지 검증.
  - `catastrophicReplaceReturnsClippedInputWithoutLeakingThreads`: `replace()` 폭주 시 원문 반환 및 스레드 미생성 검증.
  - `lruCacheReusesPatternsAndCapsSize`: 동일 패턴 재사용 및 `MAX_CACHE_SIZE(128)` 상한 유지 검증.
  - `validateRejectsLongInvalidAndNestedQuantifierPatterns`: 길이 초과·문법 오류·중첩 수량자 거부 및 정상 패턴 허용 검증.
- **기기에서만 확인 가능한 것**
  - Android ART(ICU 정규식 엔진)에서 다양한 사용자 입력 패턴의 실제 50ms 컷오프 응답성과 배터리·CPU 프로파일.

---

## P0-6. 규칙 테스트 버튼이 메인 스레드를 수 초간 멈춤 (`99f0603`)

- **무엇을 바꿨나**
  - `ui/ManageScreens.kt`, `res/values/strings.xml`: `evaluateRuleAgainstRecent()`를 `Dispatchers.IO`로 분리하고 각 샘플 평가 전 `ensureActive()`로 취소 반응성을 확보. `RuleEditScreen`의 "Test with recent notifications" 버튼이 코루틴으로 비동기 실행하며 진행 중 `CircularProgressIndicator`와 `"Testing recent notifications…"` 문구를 표시하고, 재탭이나 화면 이탈 시 이전 테스트 작업을 즉시 취소하도록 수정.
- **어떤 테스트로 고정했나** (`app/src/test/java/app/notibridge/RuleTestAsyncTest.kt`)
  - `evaluatesRecentRingOffCallerThreadAndCountsMatches`: 200건 `RecentRing` 평가가 호출(메인) 스레드가 아닌 IO 워커 스레드에서 실행되고 일치 건수를 정확히 집계하는지 검증.
  - `cancellationStopsRuleTestPromptly`: 느린 정규식 규칙 테스트 도중 코루틴 취소 시 즉시 `CancellationException`으로 중단되는지 검증.
- **기기에서만 확인 가능한 것**
  - 최근 알림 200건이 찬 상태에서 규칙 테스트 버튼을 눌렀을 때 스크롤·뒤로가기·입력 프레임 드랍 없이 진행 표시가 자연스럽게 보였다가 결과로 전환되는지.
