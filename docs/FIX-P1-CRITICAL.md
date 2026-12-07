# NotiBridge 필수 결함 9건 수정 (4차) 내역 및 검증

- 기준 커밋: `3253cf6` (3차 완료) 위 `feat/notibridge` 브랜치 로컬 커밋 (push 없음)
- 추가 의존성: **`com.google.re2j:re2j:1.7`** (`gradle/libs.versions.toml`, `core/build.gradle.kts` — 1번 선형 정규식 엔진용)

## 커밋 목록 (시간순, `3253cf6` 위)

| 커밋 | 항목 | 요약 |
| --- | --- | --- |
| `aa537b7` | 1번 | `fix(core): SafeRegex를 RE2J 선형 시간 엔진으로 교체하고 미지원 문법·중첩 수량자 검증 강화` |
| `e8ec3e0` | 2, 5, 7번 | `fix(ui): 회전 상태 보존(조건·마스킹·헤더), 웹훅 삭제 시 규칙 정리·홈 부분 고아 경고 및 마스킹 정규식 검증` |
| `40385aa` | 3, 4, 8번 | `fix(delivery): 비활성 웹훅 큐 차단 제거, 짧은 재시도 우선 예약 및 동일 웹훅 중복 규칙 합침` |
| `8c00757` | 6번 | `fix(storage): Import 단일 트랜잭션 병합·충돌 시 신규 ID 매핑 및 정규식 사전 검증` |
| `72be496` | 9번 | `fix(ui): BatteryLife 사이드로드 근거·억제 명시, 미사용 문자열 정리 및 lint 기준선 구성` |

---

## 결함별 수정 내역 및 안드로이드 안전 근거

### 1. 정규식 시간 제한이 안드로이드에서 동작하지 않음 (최우선)
- **원인**: 기존 `SafeRegex`의 `BoundedCharSequence`는 `CharSequence.charAt()` 호출 시점에 데드라인을 검사했다. 데스크톱 JVM `java.util.regex`와 달리 안드로이드의 `java.util.regex`는 네이티브 ICU 엔진으로 문자열 전체를 넘기므로 `charAt()`이 호출되지 않아 시간 제한이 전혀 작동하지 않았다. 또한 `(a|aa){1,40}b` 같은 모호한 교대 반복 패턴이 저장 전 검사를 통과했다.
- **고친 방법**:
  - `com.google.re2j:re2j:1.7`을 `:core`에 추가하고 `SafeRegex`의 컴파일·실행·치환(`test`, `replace`, `compileOrNull`)을 **`com.google.re2j.Pattern`**으로 전면 교체했다(`core/src/main/kotlin/app/notibridge/core/SafeRegex.kt`). `BoundedCharSequence` 및 `java.util.regex` 의존을 완전히 제거했다.
  - 저장/가져오기 사전 검증(`SafeRegex.validate`)에서 `too_long`(512자 초과), `unsupported_syntax`(RE2 미지원 lookaround `(?=`/`(?!`/`(?<=`/`(?<!` 및 역참조 `\1`–`\9`), `nested_quantifier`(중첩 수량자 및 반복 상한 `MAX_REPEAT_COUNT = 200` 초과), `syntax`(RE2 컴파일 오류)를 구분해 거부하고, UI(`ManageScreens.kt`)에서 미지원 문법 오류를 별도 문구(`rules_unsupported_regex`)로 명확히 안내한다.
- **재현 테스트**: `SafeRegexTest.catastrophicPatternsFinishInLinearTimeOnRe2jWithoutBacktracking`, `catastrophicReplaceFinishesQuicklyAndPreservesInputOnNoMatch`, `validateRejectsLongInvalidUnsupportedAndNestedQuantifierPatterns` — `charAt()`에 전혀 의존하지 않고, 3,500자 입력에 대해 `(a|aa){1,40}b`, `(a+)+$`, `([a-z]+)+b` 15회 실행이 1초 미만 선형 시간으로 종료됨과 lookaround/역참조/중첩수량자 거부를 검증.
- **안드로이드에서 실제로 안전한 근거**: RE2J는 순수 자바 바이트코드로 구현된 비백트래킹 NFA/DFA 엔진(Google RE2 포트)으로 안드로이드 ART에서도 JVM과 **동일한 바이트코드 경로**로 실행된다. 네이티브 ICU나 `CharSequence.charAt()` 콜백에 일절 의존하지 않으며, 입력 길이 상한(`MAX_INPUT = 4,000`)과 반복 상한(`MAX_REPEAT_COUNT = 200`)이 함께 적용되어 최악의 패턴도 $O(n \cdot m)$ 선형 시간 내에 종료된다.

### 2. 회전 후 저장하면 조건·마스킹·헤더가 지워짐
- **원인**: `RuleEditScreen`의 `loaded`는 `rememberSaveable`인 반면 `groups`/`masks`는 `remember`였고, `WebhookEditor`의 `loaded`는 `rememberSaveable`인 반면 `headers`(`keepCipher` 포함)는 `remember`였다. 화면 회전·테마 전환 후 `loaded == true`로 DB 재조회가 건너뛰어지고 빈 상태로 저장돼 조건/마스킹/인증 헤더가 덮어써졌다.
- **고친 방법**: `RuleGroupsSaver`, `RuleMasksSaver`, `HeaderDraftsSaver`(Base64 직렬화로 `keepCipher` 암호문 보존)를 구현해 `groups`, `masks`, `headers`를 모두 `rememberSaveable(id, stateSaver = ...)`로 승격했다(`app/src/main/java/app/notibridge/ui/ManageScreens.kt`).
- **재현 테스트**: `UiStateAndCleanupTest.rotationStateSaversPreserveRuleConditionsMasksAndWebhookHeaders` — 조건·마스킹·암호문 `keepCipher` 포함 헤더의 직렬화/복원 라운드트립과 복원 상태 저장 후 DB 내 Authorization/커스텀 헤더 보존을 검증.
- **안드로이드에서 실제로 안전한 근거**: `rememberSaveable`이 Activity `onSaveInstanceState` Bundle에 JSON 문자열을 저장하므로 화면 회전·다크모드 전환·프로세스 재생성 모두에서 `loaded`와 동일한 수명으로 복원되며, `keepCipher`는 Keystore AES-256-GCM 암호문이므로 평문 노출 없이 기존 인증 헤더가 유지된다.

### 3. 꺼진 웹훅 대기 건이 30칸을 채우면 전체 전송 정지
- **원인**: `BridgeDao.due()`가 비활성(`enabled = 0`)·일시정지(`pausedReason IS NOT NULL`) 웹훅의 `PENDING` 행까지 `LIMIT 30`으로 먼저 가져오고 `Deliverer.runPass`가 이를 `continue`로 건너뛰면서 30칸을 소진해 다른 활성 웹훅의 전송과 `soonest()` 재시도 예약이 멈췄다.
- **고친 방법**: `BridgeDao.due()`와 `BridgeDao.soonest()`를 `LEFT JOIN destination`으로 수정해 `dest.id IS NULL OR (dest.enabled = 1 AND dest.pausedReason IS NULL)` 조건을 쿼리 단계에서 적용했다(`app/src/main/java/app/notibridge/storage/Db.kt`). 또한 웹훅 저장(활성화)/재개 시 `scheduler.enqueue(0L)`를 호출해 다시 켠 웹훅의 밀린 건이 즉시 전송되게 했다(`ManageScreens.kt`).
- **재현 테스트**: `DeliveryQueueAndSchedulingTest.disabledWebhookBacklogOf30DoesNotStarveActiveWebhookAndDrainsWhenReenabled` — 꺼진 웹훅 35건 + 활성 웹훅 1건에서 활성 웹훅 즉시 전송, 이후 꺼진 웹훅을 다시 켰을 때 35건 정상 전송 검증.
- **안드로이드에서 실제로 안전한 근거**: SQLite 쿼리 레벨에서 비활성/일시정지 웹훅 행을 제외하므로 `LIMIT 30` 슬롯을 점유할 수 없고, `dest.id IS NULL`은 포함시켜 고아 행 정리 경로도 유지된다.

### 4. 짧은 재시도가 긴 재시도 뒤로 밀림
- **원인**: `DrainScheduler.enqueueWork`가 지연 작업(`DELAYED_NAME`)에 `APPEND_OR_REPLACE` 또는 `KEEP`을 사용해 6시간 지연 작업이 대기 중일 때 10초 재시도가 뒤에 체이닝되거나 무시됐다.
- **고친 방법**: `DrainScheduler.enqueueDelayedWork`를 분리해 `DELAYED_NAME`의 현재 `WorkInfo` 상태를 확인한다(`app/src/main/java/app/notibridge/delivery/Webhook.kt`). 실행 중인 작업(`RUNNING`)이 있으면 기존 보호 정책(`APPEND_OR_REPLACE`)으로 절대 취소하지 않고, 대기 중(`ENQUEUED`/`BLOCKED`)만 있을 때는 `minOf(scheduledDelayedAtMs, nextScheduleTimeMillis)`보다 더 이른 지연일 때만 `REPLACE`로 앞당기고 더 긴 지연은 무시한다. 즉시 드레인(`NAME`)의 `KEEP` 및 `activeDrains`/`pendingImmediate` 보호 경로는 그대로 유지했다.
- **재현 테스트**: `DeliveryQueueAndSchedulingTest.shorterRetryReplacesLongerPendingDelayWithoutBeingChainedBehindIt` (6시간 대기 → 10초 선점 교체 → 다시 6시간 요청 시 10초 유지) + 기존 `DrainSchedulerAndCancellationTest` 3건 전원 통과(실행 중 취소·중복 전송 없음).
- **안드로이드에서 실제로 안전한 근거**: WorkManager의 `WorkInfo.State.RUNNING` 체크와 `NAME`/`DELAYED_NAME` 분리를 통해 실행 중인 워커 취소(중복 전송 원인) 없이 대기 중인 타이머만 더 짧은 시각으로 안전하게 교체한다.

### 5. 웹훅 삭제 후 규칙이 남아 DEAD만 쌓임 + 홈 부분 고아 경고 누락
- **원인**: 웹훅 삭제 시 `deleteDestination`만 호출해 참조 규칙과 대기 중 전송이 남아 알림마다 `DEAD/config`와 실패 알림이 발생했고, `hasMissingWebhook`이 `active.all`을 써서 모든 규칙이 끊겨야만 홈 경고가 표시됐다.
- **고친 방법**:
  - `BridgeDao.deleteDestinationAndDetachRules` `@Transaction`을 추가해 삭제 시 참조 규칙을 비활성화·연결 해제(`enabled = 0, destinationId = ''`)하고 해당 웹훅의 대기/보류 전송 행을 정리한 뒤 웹훅을 삭제한다(`Db.kt`). 삭제 확인 대화상자에 영향받는 규칙 수를 표시한다(`ManageScreens.kt`).
  - `hasMissingWebhook`을 `active.all` → `active.any`로 수정했다(`PrimaryScreens.kt`).
- **재현 테스트**: `UiStateAndCleanupTest.deletingWebhookDisablesRulesClearsQueueAndPreventsDeadDeliveries`, `hasMissingWebhookDetectsPartialOrphanRule`.
- **안드로이드에서 실제로 안전한 근거**: 단일 SQLite 트랜잭션으로 규칙 비활성화·대기 큐 정리·웹훅 삭제가 원자적으로 완료되어 삭제 직후 들어오는 알림도 DEAD를 만들지 않는다.

### 6. Import가 기존 웹훅을 덮어씀 + 비원자적 + 정규식 미검사
- **원인**: `importConfigJson`이 `upsertDestination`(`INSERT OR REPLACE`)을 트랜잭션 없이 반복 호출해 같은 ID 웹훅의 `HeaderEntity`가 `ON DELETE CASCADE`로 삭제되고 `hmacEnabled=false`/`hmacSecretCipher=null`로 초기화됐으며, 가져온 규칙의 정규식을 검사하지 않았다.
- **고친 방법**:
  - DB 쓰기 전에 모든 가져올 규칙의 조건·마스킹 정규식을 `validateRuleRegexes`로 사전 검증하고, 실패 시 DB 변경 없이 `INVALID_REGEX` / `UNSUPPORTED_REGEX`로 취소한다(`ManageScreens.kt`).
  - `BridgeDao.importBackupAtomically` `@Transaction`을 추가해 같은 ID+같은 URL이면 `UPDATE`로 메타데이터만 갱신(헤더·HMAC 보존), 같은 ID+다른 URL이면 새 ULID를 할당하고 가져온 규칙의 `destinationId`를 재매핑해 기존 웹훅과 비밀값을 보존한다(`Db.kt`).
- **재현 테스트**: `ImportExportTest.importMergesSameUrlWebhookPreservingHeadersAndHmacAndRemapsDifferentUrl`, `importRejectsUnsafeOrUnsupportedRegexWithoutPartialWrite`.
- **안드로이드에서 실제로 안전한 근거**: Room `@Transaction`이 실패 시 전체 롤백을 보장하고, SQL `UPDATE`는 부모 행 삭제를 일으키지 않아 외래키 `ON DELETE CASCADE`로 인한 헤더 소실이 구조적으로 불가능하다.

### 7. 마스킹 규칙 정규식 미검사
- **원인**: `RuleEditScreen` 저장 시 `groups` 조건 정규식만 `SafeRegex.validate`로 검사하고 `masks` 정규식은 누락돼 있었다.
- **고친 방법**: 공통 `validateRuleRegexes(groups, masks)`를 도입해 조건과 마스킹 규칙 양쪽 모두 RE2J 호환성·문법·안전성을 검사하도록 통일했다(`ManageScreens.kt`).
- **재현 테스트**: `UiStateAndCleanupTest.validateRuleRegexesChecksBothConditionsAndMasks`.
- **안드로이드에서 실제로 안전한 근거**: UI 저장과 JSON Import가 동일한 `validateRuleRegexes` → `SafeRegex.validate`를 거쳐 위험·미지원 정규식이 DB에 저장되기 전에 차단된다.

### 8. 같은 웹훅·같은 이벤트에 규칙 2개 매칭 시 같은 Idempotency-Key로 중복 전송
- **원인**: 같은 알림이 동일 웹훅을 가리키는 규칙 2개에 매칭되면 동일한 `event.id`를 `Idempotency-Key`로 실은 요청이 2번 전송됐다.
- **고친 방법**: `Pipeline.onPosted`에서 우선순위 내림차순으로 평가된 `actionable` 목록에 `.distinctBy { (_, destId) -> destId }`를 적용해 동일 이벤트·동일 웹훅 전송을 최우선 규칙 1건으로 합쳤다(`app/src/main/java/app/notibridge/pipeline/Pipeline.kt`). 서로 다른 웹훅에 대한 다중 규칙 정책 격리(`MultiRuleBodyPolicyTest`)는 그대로 유지된다.
- **재현 테스트**: `DeliveryQueueAndSchedulingTest.twoRulesTargetingSameWebhookCollapseToSingleHighestPriorityDelivery` + 기존 `MultiRuleBodyPolicyTest` 2건, `CaptureOnceTest` 1건 통과.
- **안드로이드에서 실제로 안전한 근거**: 동일 웹훅에 동일 이벤트가 최대 1건만 큐잉되므로 중복 HTTP 요청·`Idempotency-Key` 충돌·불필요한 네트워크/배터리 소모가 모두 제거된다.

### 9. Lint 정리 (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 및 기준선)
- **원인**: 사이드로드 전용 앱에서 의도적으로 사용하는 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`에 `BatteryLife` 경고가 뜨고, 48건의 의존성 업데이트 경고에 신규 경고가 묻히고 있었다.
- **고친 방법**:
  - `README.md`, `AndroidManifest.xml`, `PrimaryScreens.kt`(`@SuppressLint("BatteryLife")`)에 사이드로드 전제와 근거를 명시해 `BatteryLife` 경고를 제거했다.
  - 미사용 문자열 `dest_delete_confirm_body`를 EN·KO에서 제거해 `UnusedResources` 경고를 해소했다.
  - 기존 의존성 업그레이드(48건)는 범위 밖이므로 건드리지 않고, `app/build.gradle.kts`에 `lint { baseline = file("lint-baseline.xml") }`을 설정하고 `app/lint-baseline.xml`을 생성해 이후 `:app:lintDebug`에서 새 경고가 즉시 드러나게 했다.
- **검증**: `./gradlew :app:lintDebug` 실행 결과 **신규 경고 0건**(기존 63건 기준선 분리, `BatteryLife`·`UnusedResources` 0건).

---

## 최종 검증 결과

```bash
./gradlew :core:test --rerun-tasks
./gradlew :app:assembleDebug :app:testDebugUnitTest --rerun-tasks
./gradlew :app:lintDebug
```

- `:core:test`: **51개 통과, 0 실패, 0 오류, 0 건너뜀** (8개 스위트)
- `:app:assembleDebug`: **성공**
- `:app:testDebugUnitTest`: **53개 통과, 0 실패, 0 오류, 0 건너뜀** (17개 스위트 — 기존 95건 무손상 + 신규 9건, 총 **104개 전원 통과**)
- `:app:lintDebug`: **성공, 신규 경고 0건**
- EN/KO 문자열 리소스: **241개 키 1:1 및 포맷 지정자 일치**

## 기기에서만 확인 가능한 항목

1. **실기기 회전·다크모드 전환 UX(2번)**: `RuleEditScreen`/`WebhookEditor`에서 편집 중 화면 회전 및 프로세스 백그라운드 복귀 후 저장 시 조건·마스킹·비밀 헤더 유지 확인.
2. **WorkManager Doze 환경 지연 재시도 선점(4번)**: 실기기에서 긴 재시도 예약 후 짧은 재시도가 실제로 앞당겨 실행되는지 `adb shell dumpsys jobscheduler`로 확인.
3. **RE2J ART 런타임 동작(1번)**: 실기기에서 복잡한 규칙 정규식 저장/차단 및 알림 수신 시 알림 스레드 지연 없음 확인.
