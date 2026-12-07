# NotiBridge P1 안정성·자원 최적화 (3차) 내역 및 검증

- 기준 커밋: `47ff8f8` (2차 UI/UX 개혁 완료) 위 `feat/notibridge` 브랜치 로컬 커밋
- 목적: **같은 일을 하면서 발열·메모리·배터리 소모를 실질적으로 줄이고**, 크래시·데이터 유실·중복 전송을 제거한다 (`docs/REVIEW-2026-12-07.md` P1 절 + 추가 자원 절감 지시).
- 신규 상주 자원 추가: **신규 스레드 0개 · 신규 타이머 0개 · 신규 워커 0개**

## 자원 절감 요약 표 (필수 기준: 전 항목 증가 없음)

| 자원 | 지표 | 변경 전 (`47ff8f8`) | 변경 후 (`HEAD`) | 근거(파일:줄) |
|---|---|---|---|---|
| 스레드/타이머 | 생성 지점 수 | 전용 스레드풀 1(`Executors.newSingleThreadExecutor`), 앱 스코프 1(`CoroutineScope(IO)`), OkHttp 기본 디스패처(`maxRequests=64`), UI 상대시각 루프 2(`30s` 주기), 타이머/Handler 0 | 전용 스레드풀 1(동일), 앱 스코프 1(동일, 1차 즉시 전송 재사용), OkHttp 디스패처 상한 축소(`maxRequests=16, perHost=4`), UI 상대시각 루프 2(`60s` 주기, 화면 표시 중에만), 타이머/Handler 0 (**신규 생성 0**) | `NotifListener.kt:19`, `NotiBridgeApp.kt:98-109,135`, `Deliverer.kt:121,476`, `PrimaryScreens.kt:95,274` |
| 배터리 | 앱이 깨어나는 경로 수 / 주기 | 경로 4개: ① `NotifListener` OS 콜백(진행형·진행률·onlyAlertOnce 포함 전량 처리) ② `WatchdogWorker` **15분**(96회/일) ③ `MaintenanceWorker` **24시간**(제약 없음) ④ `DeliveryWorker` 알림마다 매번 WorkManager 기상 | 경로 4개(신규 경로 0): ① `NotifListener` 진행형/상시/진행률/중복 초기 차단 ② `WatchdogWorker` **60분**(24회/일, **-75%**) ③ `MaintenanceWorker` **24시간 + `requiresBatteryNotLow=true`** ④ `DeliveryWorker` 리스너 1차 즉시 전송 성공 시 WorkManager 기상 0(실패·재시도만 기상) — 코드상 기상 대폭 감소, 실측 필요 | `NotiBridgeApp.kt:58-76,89-90,135`, `NotifListener.kt:60-71`, `Normalizer.kt:skipReason`, `Workers.kt:63-134` |
| 네트워크 | 알림 1건당 요청 수(최악) | 진행률/상시 알림 갱신마다 전송 + 3xx 리다이렉트·연결오류 자동 재시도(`retryOnConnectionFailure=true`) + 10분 초과 `SENDING` 잔류 중복 전송 + 재연결 시 `activeNotifications` 전량 전송 | 진행형·상시·본인발신·중복·재연결 과거분 **0건**, 3xx 즉시 `DEAD`(1회 종료), `retryOnConnectionFailure=false`, 실행 예산(8분/15초)으로 중복 전송 차단, 시간당 상한 이중 집계 제거 — 정상 매칭 규칙당 1회 | `NotifListener.kt:22-39,163-180`, `Webhook.kt:141-143,158-174`, `NotiBridgeApp.kt:105-110`, `Deliverer.kt:87-170` |
| 메모리 | 건당 피크 할당(추정 근거) | 응답 본문 `body.string()` 무제한(수 MB~OOM 위험) + 알림 원본 문자열/메시지 배열 무제한 + `RecentRing`(200건) 본문 무제한 + 활동 목록 200건 전체 본문(최대 ~1.6 MB) 복호화 유지 | 응답 읽기 **1 KiB**(`peekBody(1024)` / 스니펫 200자) + 알림 추출 문자열 **4,100자**·메시지 **50건**·`textLines` **32줄** 상한 + `RecentRing` 200건×본문 **1,024자**(최대 ~0.5 MB) + 활동 목록 200건×**240자**(최대 ~96 KB) — 코드상 상한 확정, 실측 필요 | `Webhook.kt:160,207`, `NotifListener.kt:119-121,146-210`, `Pipeline.kt:44-63`, `PrimaryScreens.kt:539,553` |
| DB | 알림 1건당 스캔 행·쿼리 수 | `lastRuleMatch` 서브쿼리 풀스캔 × (메시지 수 × 규칙 수 = N×M회) + `event`/`delivery`/`conversation_watermark` 영구 누적(스캔 행 무한 증가) + 워터마크·이벤트 분리 트랜잭션(fsync 다회) + 매 암복호화 Keystore IPC | `delivery(ruleId, status)` 복합 인덱스 + `lastRuleMatches()` 일괄 조회(**쿨다운 규칙 없으면 0회, 있으면 알림당 1회**) + `MaintenanceWorker` 30일 보존 정리(`pruneOldEvents`/`pruneOldWatermarks`) + `commitCapture` 단일 트랜잭션 + Keystore 키 캐시(IPC 1회) + 앱 라벨 캐시(PM IPC 1회) | `Db.kt:125,219-236,516-556`, `Pipeline.kt:137-140,247`, `Workers.kt:126-132`, `SecretBox.kt:39,85-93`, `NotifListener.kt:124-142` |

---

## 관점별 자원 절감 분석

### 1. 배터리 (Doze 기상 경로 전수 점검)
Doze·화면 꺼짐 상태에서 앱이 깨어나는 경로는 아래 4개가 전부이며, 신규 기상 경로는 추가하지 않았다.
1. **`NotifListener` (OS 알림 바인딩 콜백)**: 진행형(`FLAG_ONGOING_EVENT`), 포그라운드 서비스(`FLAG_FOREGROUND_SERVICE`), 진행률(`EXTRA_PROGRESS_*`), `FLAG_ONLY_ALERT_ONCE` 갱신, 본인 발신 메시지를 초입에서 탈락시켜 암호화·DB 쓰기·네트워크 진입 자체를 막음.
2. **`WatchdogWorker` (주기적 WorkManager)**: 주기를 **15분 → 60분**으로 늘려 일일 기상 횟수를 **96회 → 24회(-75%)**로 절감(`NotiBridgeApp.kt:59,89`, `ExistingPeriodicWorkPolicy.UPDATE`). 또한 첫 미바인딩 관측 시 불필요한 컴포넌트 토글을 하지 않고 2분 유예(`REBIND_TOGGLE_GRACE_MS`)를 두어 정상 바인딩 재기동을 방지(`Workers.kt:80-106`).
3. **`MaintenanceWorker` (일일 WorkManager)**: 기존 24시간 주기를 유지하되 `Constraints.Builder().setRequiresBatteryNotLow(true)`를 추가해 저배터리 상태에서 DB 정리가 깨어나지 않도록 제한(`NotiBridgeApp.kt:61-67`).
4. **`DeliveryWorker` (일회성 WorkManager)**: 프로세스가 깨어있는 알림 수신 직후 기존 IO 스코프에서 1차 전송을 즉시 시도(`IMMEDIATE_RUN_BUDGET_MS = 15s`, `NotiBridgeApp.kt:135-148`)하고, 성공 시 WorkManager job 등록·기상 자체를 생략. 실패·재시도·드레인 중복 시에만 기존 `DeliveryWorker`로 합류.

### 2. 메모리 (건당 피크 할당 상한)
- **HTTP 응답 본문**: `WebhookClient.parseResponse`에서 `response.peekBody(1024L)`로 **최대 1 KiB**만 읽고 스니펫을 200자로 제한(`Webhook.kt:160,207`). 에러 페이지·대용량 응답의 OOM 경로 제거.
- **알림 추출 경계**: `NotifListener.toRaw`에서 문자열 최대 `4,100자`(4,000자 초과 시 `truncated=true` 판정 유지), `title`/`ticker` `512자`, `messages` 최근 `50건`, `textLines` `32줄`로 상한 고정(`NotifListener.kt:119-121,146-210`).
- **최근 알림 링 버퍼(`RecentRing`)**: 200건 유지하면서 건당 본문 `1,024자`, 제목·발신자 `256자`로 절단해 상주 힙 상한을 ~0.5 MB 이하로 고정(`Pipeline.kt:44-63`).
- **활동 목록 UI**: 200건 목록 표시용 `TimelineRow.body`는 2줄 미리보기에 맞춰 `240자`로 절단(`PrimaryScreens.kt:539,553`). 상세 화면(`ActivityDetailScreen`) 진입 시에만 전체 본문을 복호화.

### 3. 발열 (CPU·IPC·DB 스캔 절감)
- **DB 풀스캔 제거**: `delivery(ruleId, status)` 복합 인덱스(`MIGRATION_2_3`) + `lastRuleMatches()` 일괄 조회로 알림당 규칙 수×메시지 수 풀스캔을 0~1회 인덱스 조회로 축소(`Db.kt:125,536-556`, `Pipeline.kt:137-140`).
- **트랜잭션 통합**: `commitCapture`·`saveDestinationAtomically`로 SQLite 트랜잭션/fsync 횟수 절감(`Db.kt:219-256`).
- **반복 Binder IPC 제거**: `AndroidKeystoreSecretBox` 키 캐시(`SecretBox.kt:39,85-93`)로 매 암·복호화 Keystore IPC를 최초 1회로 축소, `NotifListener.resolveAppLabel` 캐시(상한 256개, `NotifListener.kt:124-142`)로 매 알림 `PackageManager` IPC 제거.
- **정규식/HTTP 동시성 상한**: `SafeRegex` 입력 4,000자·50ms 중단 상한 유지, `OkHttpClient` 디스패처 `maxRequests=16`/`perHost=4` 및 `ConnectionPool(5, 5m)` 적용(`NotiBridgeApp.kt:100-109`), `Deliverer` 웹훅 동시성 `Semaphore(4)` 제한(`Deliverer.kt:121,476`).
- **포그라운드 UI 틱 절반 절감**: `HomeScreen`/`ActivityScreen` 상대시각 갱신 주기를 `30s → 60s`로 조정(표시 단위 1분과 일치, `PrimaryScreens.kt:95,274`).

---

## 커밋 목록 (시간순, `47ff8f8` 위 로컬 10건)

| 커밋 | 영역 | 요약 |
| --- | --- | --- |
| `7e3e2ec` | A (코어) | 진행형·본인메시지·워터마크·OS숨김 정규화 및 중복 해시 추가 |
| `e59ae35` | A (앱/DB v3) | 리스너 필터·제거 정리·재연결 시딩 및 워치독 오탐 완화 (`MIGRATION_2_3`, `3.json`) |
| `8205d6f` | A (OTP/절단) | OTP 문맥 키워드 판정, 제목·발신자 마스킹 및 서로게이트 안전 절단 |
| `baa4ade` | B (전송 코어) | 응답 상한·3xx 즉시 실패·요청별 시각·상한 이중집계·지터·키스토어 오류 수정 |
| `79410e1` | B (병렬·즉시) | 웹훅별 병렬 전송(동시성 상한·실행 예산) 및 리스너 1차 즉시 전송 |
| `da4378e` | C (저장소/DB) | DB 보존 정리, 규칙 매칭 인덱스·일괄 조회, 원자 트랜잭션, 키 캐시 및 재전송 가드 |
| `dc8e390` | C (테스트) | DB 정리·트랜잭션·키 캐시·재전송 가드 회귀 테스트 추가 |
| `978801a` | D (Import/Export) | Export URL 평문 포함 경고 및 Import 실패·웹훅 불일치 안내 |
| `a627a68` | 문서 | P1 안정성·자원 최적화(3차) 초안 정리 |
| `f162804` | 자원 최적화 | 주기 워커 절전(60분·배터리 제약)·OkHttp 풀 상한·알림/목록 메모리 상한 및 앱 라벨 캐시 |

---

## 28개 항목별 변경 내역 및 테스트

### A. 캡처 안정성 (11건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 |
| --- | --- | --- | --- |
| 1 | 2-1.1 | `NotifListener` + `Normalizer.skipReason`에서 `FLAG_ONGOING_EVENT`, `FLAG_FOREGROUND_SERVICE`, 진행률(`EXTRA_PROGRESS_MAX > 0`/`EXTRA_PROGRESS_INDETERMINATE`), 기존 관측 알림의 `FLAG_ONLY_ALERT_ONCE` 갱신 제외 | `NormalizerP1Test`, `CaptureStabilityTest` |
| 2 | 2-1.2 | `Dedupe.contentHash`/`exactKey` 도입. 대화형은 타임스탬프 워터마크, 비대화형은 `sbnKey`별 마지막 내용 해시(`WatermarkEntity.lastContentHash`) 비교로 30초 버킷 제거 | `NormalizerP1Test`, `CaptureStabilityTest`, `DedupeTest` |
| 3 | 2-1.3 | `NotifListener.isSelfSender`로 `EXTRA_MESSAGING_PERSON`/`sender_person` 비교해 본인 발신 메시지 제외 | `NormalizerP1Test` |
| 4 | 2-1.4 | 대화형 워터마크 타임스탬프+해시 보강 및 `onNotificationRemoved` → `Pipeline.onRemoved` 삭제 정리 | `NormalizerP1Test`, `CaptureStabilityTest` |
| 5 | 2-1.5 | `onListenerConnected`에서 `activeNotifications` 시딩(`seedActive`) + `observeFloorMs` 설정으로 재연결 폭주 차단 | `NormalizerP1Test`, `CaptureStabilityTest` |
| 6 | 2-1.6 | 영어 문구 의존 제거, `android.isSensitiveContent`/`VISIBILITY_SECRET`·빈 본문 기반 `hiddenByOs` 판정 | `NormalizerP1Test` |
| 7 | 2-1.8 | `WatchdogWorker` 첫 미연결 시 2분 유예 후 토글 + 끊김 알림 `setOnlyAlertOnce(true)` + 주기 60분 절전 | 빌드·기존 테스트 |
| 8 | 2-1.9 | `NotificationManagerCompat.getEnabledListenerPackages()` 사용 (`WatchdogWorker`, `PrimaryScreens`) | 빌드·기존 테스트 |
| 9 | 2-1.10 | `OtpMasker`를 `body`·`title`·`sender` 및 `Deliverer` 템플릿 변수까지 일관 적용 | `OtpAndTruncationTest`, `RuleEngineTest` |
| 10 | 2-1.11 | `SafeRegex.clipSafely`로 4,000자 서로게이트 안전 절단 및 `Evaluated.truncated` 플래그 실제 설정 | `OtpAndTruncationTest` |
| 11 | 2-1.12 | `OtpMasker` 문맥 키워드 인접 판정 도입(연도·금액·시각·전화번호 오탐 제거) | `OtpAndTruncationTest`, `RuleEngineTest` |

### B. 전송 엔진 안정성 (9건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 |
| --- | --- | --- | --- |
| 12 | 2-2.1 | `WebhookClient.parseResponse` `response.peekBody(1024L)` 상한 읽기(스니펫 200자) | `DeliveryEngineP1Test`, `WebhookClientTest` |
| 13 | 2-2.2 | 3xx 리다이렉트 `followRedirects(false)` + `config` 오류 분류, 재시도 없이 즉시 `DEAD` + `Location` 스니펫 | `DeliveryEngineP1Test` |
| 14 | 2-2.3 | `Deliverer.sendOne` 요청 직전 `sent_at` 및 HMAC `X-NB-Timestamp` 재계산 | `DeliveryEngineP1Test` |
| 15 | 2-2.4 | `Deliverer.hold` DB 성공 건수 + 진행 중 성공 건수 분리로 시간당 상한 이중 집계 제거 | `DeliveryEngineP1Test` |
| 16 | 2-2.7 | `Backoff.nextDelayMs`에서 `maxOf(retryAfterMs, jitter(...))` 보장(조기 전송 금지) + `SecureRandom` 지터 | `BackoffP1Test`, `PayloadAndBackoffTest` |
| 17 | 2-2.8 | `Deliverer.runPass` 웹훅별 병렬(`Semaphore(4)` on `Dispatchers.IO`) + 실행 예산(8분/15초) | `ParallelAndImmediateDeliveryTest` |
| 18 | 2-2.10 | `OkHttpClient` `retryOnConnectionFailure(false)` + `ConnectionPool(5, 5m)` + `Dispatcher(16/4)` | `DeliveryEngineP1Test`, `ResourceOptimizationTest` |
| 19 | 2-2.12 | Keystore 복호화 실패 시 Authorization 미전송·401 회피, `keystore` 오류 클래스 분류 | `DeliveryEngineP1Test` |
| 20 | 2-2.11 | `Pipeline.immediateDrain`으로 리스너 1차 즉시 전송(예산 15초), 드레인 중복·실패 시 WorkManager 합류 | `ParallelAndImmediateDeliveryTest` |

### C. 저장소·성능·자원 (6건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 |
| --- | --- | --- | --- |
| 21 | 2-3.1 | `BridgeDao.pruneOldEvents`(진행/보류 중 이벤트 보호, CASCADE 정리) + `pruneOldWatermarks`를 `MaintenanceWorker`에서 실행 | `StorageStabilityTest` |
| 22 | 2-3.2 | `delivery(ruleId, status)` 인덱스(`MIGRATION_2_3`) + `lastRuleMatch` JOIN + `lastRuleMatches()` 일괄 조회 | `StorageStabilityTest` |
| 23 | 2-3.4 | `BridgeDao.commitCapture` `@Transaction`으로 이벤트·전송·워터마크 원자 저장 | `StorageStabilityTest` |
| 24 | 2-3.5 | `PrimaryScreens.checkRetryEligibility`로 만료 본문(`bodyCipher == null && bodyLen > 0`)·일시정지·삭제 웹훅 재전송 차단 및 안내 | `StorageStabilityTest` |
| 25 | 2-3.6 | `BridgeDao.saveDestinationAtomically` `@Transaction` + DB 쓰기 전 헤더 선암호화 | `StorageStabilityTest` |
| 26 | 2-3.8 | `AndroidKeystoreSecretBox` `@Volatile` 키 캐시 + 키 예외 시 무효화(`AEADBadTagException`은 유지) | `StorageStabilityTest` |

### D. 데이터 안전 (2건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 |
| --- | --- | --- | --- |
| 27 | 2-4.10 | Export 안내/완료 문구(EN·KO)에 웹훅 URL(토큰 포함) 평문 저장 경고 명시 | `ImportExportTest` |
| 28 | 2-4.9 | `importConfigJson` `ImportOutcome` 반환(읽기/JSON 실패 오류, 키·HMAC 재입력 안내, 존재하지 않는 웹훅 참조 규칙 경고) + IO 오프로드 | `ImportExportTest` |

---

## 검증 결과

### 실행 명령
```bash
./gradlew :core:test --rerun-tasks
./gradlew :app:assembleDebug :app:testDebugUnitTest --rerun-tasks
```

### 통과 결과
- `:core:test`: **51개 통과, 0 실패, 0 오류, 0 건너뜀** (8개 스위트)
- `:app:assembleDebug`: **성공** (Room v3 `3.json` 스키마 내보내기 및 APK 빌드 정상)
- `:app:testDebugUnitTest`: **44개 통과, 0 실패, 0 오류, 0 건너뜀** (15개 스위트 — `ResourceOptimizationTest` 3건 포함)
- 전체 합계: **95개 단위 테스트 전원 통과** (기존 64건 무손상 + 신규 회귀 테스트 31건)
- 문자열 리소스 정합성: `values/strings.xml` ↔ `values-ko/strings.xml` **236개 키 1:1 및 포맷 지정자 일치**

---

## 실기기에서만 확인 가능한 항목 (실측 필요)

1. **진행형/상시 알림 실알림 필터링(2-1.1)**: 음악·다운로드·내비게이션·포그라운드 서비스 알림이 실기기에서 0건 전송되는지 확인.
2. **배터리·Doze 기상 실측**: Battery Historian / 시스템 배터리 통계로 24시간 실사용 중 기상 횟수·배터리 소모율·발열 실측.
3. **Android Keystore 하드웨어 키 캐시(2-3.8)**: 잠금·Doze 상태에서 백그라운드 즉시 전송 및 잠금 해제 후 키 무효화 동작 확인.
4. **잠금화면 민감 알림 숨김(2-1.6)**: Samsung One UI / Pixel 잠금화면 내용 숨김 환경에서 `hiddenByOs=true` 동작 확인.
5. **워치독 60분 주기·리스너 1차 즉시 전송(2-1.8, 2-2.11)**: Doze 복귀 및 프로세스 재시작 시 재바인딩 안정성과 알림 수신→웹훅 도착 체감 지연 확인.
