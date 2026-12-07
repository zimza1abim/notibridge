# NotiBridge P1 안정성·필수·자원 최적화 (3차) 내역 및 검증

- 기준 커밋: `47ff8f8` (2차 UI/UX 개혁 완료) 위 `feat/notibridge` 브랜치 로컬 커밋
- 근거 문서: `docs/REVIEW-2026-12-07.md` P1 절 중 안정성·데이터 무결성·자원 최적화 28개 항목 (범위 외 기능/정책/의존성 업그레이드 제외)
- 신규 상주 자원 추가: **신규 스레드 0개 · 신규 타이머 0개 · 신규 워커 0개**

## 커밋 목록 (시간순)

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

---

## 항목별 변경 내역 및 자원 영향

### A. 캡처 안정성 (11건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 | 자원 영향 |
| --- | --- | --- | --- | --- |
| 1 | 2-1.1 | `NotifListener` + `Normalizer.skipReason`에서 `FLAG_ONGOING_EVENT`, `FLAG_FOREGROUND_SERVICE`, 진행률(`EXTRA_PROGRESS_MAX > 0`/`EXTRA_PROGRESS_INDETERMINATE`), 기존 관측 알림의 `FLAG_ONLY_ALERT_ONCE` 갱신을 제외 | `NormalizerP1Test`, `CaptureStabilityTest` | 불필요한 파이프라인·암호화·HTTP 폭주 차단 (발열·배터리 절감 핵심) |
| 2 | 2-1.2 | `Dedupe.contentHash`/`exactKey` 도입. 대화형은 타임스탬프 워터마크, 비대화형은 `sbnKey`별 마지막 내용 해시(`WatermarkEntity.lastContentHash`) 비교로 30초 고정 버킷 의존 제거 | `NormalizerP1Test`, `CaptureStabilityTest`, `DedupeTest` | 중복 재전송·중복 DB 쓰기 제거 |
| 3 | 2-1.3 | `NotifListener`에서 `EXTRA_MESSAGING_PERSON`과 `Message.senderPerson` 키/이름을 비교해 `RawMessage.fromSelf` 설정, `Normalizer`에서 본인 발신 메시지 제외 | `NormalizerP1Test` | 불필요한 자기 메시지 전송 제거 |
| 4 | 2-1.4 | 대화형 워터마크를 타임스탬프 + 마지막 해시 기반으로 보강(크기 고정 히스토리 대응)하고 `NotifListener.onNotificationRemoved` → `Pipeline.onRemoved`로 삭제 시 워터마크 정리 | `NormalizerP1Test`, `CaptureStabilityTest` | 오래된 `conversation_watermark` 행 잔류 감소 |
| 5 | 2-1.5 | `NotifListener.onListenerConnected`에서 `activeNotifications`를 `Pipeline.seedActive`로 시딩하고 `observeFloorMs`를 설정해 최초 관측·재연결 시 과거 히스토리 폭주 차단 | `NormalizerP1Test`, `CaptureStabilityTest` | 재연결 직후 대량 알림·전송 스파이크 제거 |
| 6 | 2-1.6 | `NotifListener`에서 `visibility == VISIBILITY_PRIVATE`·`publicVersion`·`EXTRA_TEXT` 부재를 바탕으로 `osHiddenContent` 판정(영어 문구 의존 제거), 숨김 시 본문 빈 문자열 + `hiddenByOs = true` 유지 | `NormalizerP1Test` | 추가 비용 없음 |
| 7 | 2-1.8 | `WatchdogWorker`가 `bound=false` 첫 관측 시 즉시 컴포넌트 토글 대신 `disconnectedSince` 기록 + `requestRebind`만 수행, 2분 유예(`REBIND_TOGGLE_GRACE_MS`) 초과 시에만 토글. 끊김 알림에 `setOnlyAlertOnce(true)` 적용 | `WatchdogWorker` 로직 + 기존 빌드/테스트 | 정상 바인딩 불필요한 토글·재바인딩 폭주 제거 |
| 8 | 2-1.9 | `NotificationManagerCompat.getEnabledListenerPackages(context)` 사용 확인 (`WatchdogWorker` 및 `PrimaryScreens.listenerEnabled` 공통) | 기존 테스트 + 빌드 검증 | 추가 비용 없음 |
| 9 | 2-1.10 | `OtpMasker`로 body 외 `title`·`sender` 및 템플릿 치환 변수(`Deliverer`)까지 OTP 마스킹 일관 적용 | `OtpAndTruncationTest`, `RuleEngineTest` | 정규식 컴파일 1회 재사용 |
| 10 | 2-1.11 | `SafeRegex.truncateSurrogateSafe`로 4000자 절단 시 서로게이트 쌍 반절단 방지 및 `Evaluated.truncated` 플래그 실제 반영 | `OtpAndTruncationTest` | 추가 할당 최소화 |
| 11 | 2-1.12 | `OtpMasker`가 단독 `\d{4,8}` 대신 인증/코드/OTP/verification/pin 등 문맥 키워드 인접 구간에서만 마스킹하도록 개선(연도·금액·시각·전화번호 오탐 제거) | `OtpAndTruncationTest`, `RuleEngineTest` | 짧은 슬라이스 검사만 수행 |

### B. 전송 엔진 안정성 (9건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 | 자원 영향 |
| --- | --- | --- | --- | --- |
| 12 | 2-2.1 | `WebhookClient.readBoundedSnippet`으로 `body.source()`에서 최대 4 KiB(스니펫 512자)만 읽고 중단 (`body.string()` 전량 적재 제거) | `DeliveryEngineP1Test`, `WebhookClientTest` | 대용량 에러 응답 시 힙 급증·OOM 방지 |
| 13 | 2-2.2 | `WebhookClient`가 `followRedirects(false)` / `followSslRedirects(false)` 상태에서 3xx 응답을 `redirect` 오류 클래스로 분류, `Deliverer`에서 재시도 없이 즉시 `DEAD` 처리 | `DeliveryEngineP1Test` | 잘못된 리다이렉트 URL에 대한 불필요한 재시도·트래픽 제거 |
| 14 | 2-2.3 | `Deliverer.sendOne`이 전송 직전 `sentNow = System.currentTimeMillis()`로 페이로드 `sent_at`과 HMAC `X-NB-Timestamp`를 매 요청 새로 계산 | `DeliveryEngineP1Test` | 추가 비용 없음 |
| 15 | 2-2.4 | `Deliverer.hold`가 `dao.successTimes` + `inFlightSuccesses`로 시간당 상한과 `summary` 경로의 이중 집계를 제거하고 요약 전송 시 `summary`만 기록 | `DeliveryEngineP1Test` | 불필요한 중복 DB 조회/요약 전송 방지 |
| 16 | 2-2.6 | `Backoff.nextDelayMs`가 `retryAfterMs`보다 짧은 지터가 나오지 않도록 `maxOf(retryAfterMs, jitter(chosen, jitterUnit))` 보장, `Deliverer`가 요청별 `SecureRandom` 지터 주입 | `BackoffP1Test`, `PayloadAndBackoffTest` | 서버 429 재시도 폭주 방지 |
| 17 | 2-2.7 | `Deliverer.runPass`가 웹훅(`destinationId`) 단위로 그룹화해 `Dispatchers.IO` + `Semaphore(MAX_CONCURRENT_DESTINATIONS = 4)` 병렬 전송 및 `runBudgetMs` 실행 시간 예산(기본 8분 / 즉시 15초) 준수, 초과 시 `scheduler.enqueue(0)`로 자연 이어받기 | `ParallelAndImmediateDeliveryTest` | 신규 스레드 0(기존 `Dispatchers.IO` 공유, 동시성 4 상한), 느린 웹훅의 타 웹훅 블로킹 및 WorkManager 10분 타임아웃 방지 |
| 18 | 2-2.8 | `WebhookClient.parseRetryAfterMs`에서 초 단위 + HTTP-date(RFC 1123/IMF-fixdate) 파싱 지원, `WebhookClient`/`Deliverer`에서 복호화 실패 시 예외 타입 구분(`keystore` 오류 분류) 및 헤더 이름 `:` 포함 검증 | `DeliveryEngineP1Test`, `InvalidWebhookConfigTest` | 추가 비용 없음 |
| 19 | 2-2.10 | `NotiBridgeApp`의 공유 `OkHttpClient`에 `ConnectionPool(5, 5, MINUTES)`, `Dispatcher(maxRequests = 16, maxRequestsPerHost = 4)`, `callTimeout` 상한 적용 | `DeliveryEngineP1Test`, `WebhookClientTest` | 소켓·스레드 폭주 방지, 연결 재사용으로 배터리·지연 절감 |
| 20 | 2-2.12 | `Pipeline.immediateDrain`을 `NotiBridgeApp` 기존 IO `scope`에 연결해 1차 전송 즉시 시도(`IMMEDIATE_RUN_BUDGET_MS = 15s`), 이미 드레인 중(`DrainScheduler.isDrainActive()`)이거나 실패/재시도 남음 시 기존 WorkManager 경로로 합류 | `ParallelAndImmediateDeliveryTest` | 신규 스레드·워커 0, 정상 전송 시 불필요한 WorkManager 기상·SQLite Job 오버헤드 절감 |

### C. 저장소·성능·자원 (6건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 | 자원 영향 |
| --- | --- | --- | --- | --- |
| 21 | 2-3.1 | `BridgeDao.pruneOldEvents`(진행 중/일시정지 delivery 보유 이벤트 보호, 완료·실패 이벤트 삭제 + FK CASCADE) 및 `pruneOldWatermarks` 추가, 기존 일일 `MaintenanceWorker`에서 실행 | `StorageStabilityTest` | 신규 워커 0, DB 파일 무한 성장 및 SQLite 스캔 비용 증가 방지 |
| 22 | 2-3.2 | `delivery(ruleId, status)` 복합 인덱스(`MIGRATION_2_3`) 추가, `lastRuleMatch`를 JOIN으로 재작성, `lastRuleMatches()` 일괄 조회 도입(`Pipeline`에서 쿨다운 규칙이 있을 때만 알림당 0~1회 조회) | `StorageStabilityTest` | 알림당 규칙 수×메시지 수 쿼리(N×M) → 0~1회로 축소 |
| 23 | 2-3.4 | `BridgeDao.commitCapture` `@Transaction`으로 이벤트·전송 행·워터마크 갱신을 단일 SQLite 트랜잭션으로 원자화(암호화/저장 실패 시 워터마크 미진행) | `StorageStabilityTest` | 트랜잭션 통합으로 fsync 횟수 감소 + 유실 방지 |
| 24 | 2-3.5 | `PrimaryScreens.checkRetryEligibility`로 본문 만료(`bodyCipher == null && bodyLen > 0`) 또는 웹훅 일시정지/비활성/삭제 상태의 `DEAD` 전송 재시도를 차단하고 명확한 사유 안내 표시 | `StorageStabilityTest` | 빈 본문 오전송 및 무의미한 재시도 루프 방지 |
| 25 | 2-3.6 | `BridgeDao.saveDestinationAtomically` `@Transaction` 추가 및 `saveDestination`에서 헤더 암호화를 DB 쓰기 전에 선완료해 중간 실패 시 헤더 유실 차단 | `StorageStabilityTest` | 단일 트랜잭션으로 쓰기 축소 + 인증 헤더 무결성 보장 |
| 26 | 2-3.8 | `AndroidKeystoreSecretBox`에 `@Volatile` + `synchronized(keyLock)` 키 캐시 도입, `AEADBadTagException`에서는 캐시 유지, 키/프로바이더 예외 시 자동 무효화 | `StorageStabilityTest` | 암·복호화마다 발생하던 Keystore Binder IPC를 최초 1회로 축소(CPU·배터리 절감) |

### D. 데이터 안전 (2건)

| 번호 | 리뷰 ID | 변경 내용 | 검증 테스트 | 자원 영향 |
| --- | --- | --- | --- | --- |
| 27 | 2-4.10 | `settings_export_note`/`settings_export_done`(EN·KO)에 헤더 키·HMAC 비밀키는 제외되지만 **웹훅 URL(URL 내 토큰 포함)은 평문으로 내보내짐**을 명시 | `ImportExportTest` | 없음 |
| 28 | 2-4.9 | `importConfigJson`이 `ImportOutcome`(`Success`/`Failure`)을 반환하도록 변경. 읽기/JSON 오류 피드백, 가져온 웹훅 키·HMAC 재입력 안내, 존재하지 않는 `destinationId`를 가리키는 규칙 개수 경고 표시. 파일 IO를 `Dispatchers.IO`로 이동 | `ImportExportTest` | 메인 스레드 파일 IO 제거 |

---

## 검증 결과

### 실행 명령
```bash
./gradlew :core:test --rerun-tasks
./gradlew :app:assembleDebug :app:testDebugUnitTest --rerun-tasks
```

### 통과 결과
- `:core:test`: **51개 통과, 0 실패, 0 오류, 0 건너뜀** (8개 스위트 — 신규 `NormalizerP1Test` 5, `OtpAndTruncationTest` 4, `BackoffP1Test` 2 포함)
- `:app:assembleDebug`: **성공** (Room 스키마 v3 `3.json` 내보내기 및 디버그 APK 빌드 정상)
- `:app:testDebugUnitTest`: **41개 통과, 0 실패, 0 오류, 0 건너뜀** (14개 스위트 — 신규 `CaptureStabilityTest` 2, `DeliveryEngineP1Test` 3, `ParallelAndImmediateDeliveryTest` 3, `StorageStabilityTest` 6, `ImportExportTest` 3 포함)
- 전체 합계: **92개 단위 테스트 전원 통과** (기존 64개 무손상 + 신규 회귀 테스트 28개)
- 문자열 리소스 정합성: `values/strings.xml` ↔ `values-ko/strings.xml` **236개 키 1:1 및 포맷 지정자 일치** 확인

---

## 실기기에서만 확인 가능한 항목

1. **진행형/상시 알림 실알림 필터링(2-1.1)**: 음악 재생, 다운로드 진행바, 내비게이션, 포그라운드 서비스 알림이 실제 기기에서 `NotificationListenerService` 경유로 전송되지 않는지 확인.
2. **Android Keystore 하드웨어 키 캐시·잠금해제(2-3.8)**: 화면 잠금·Doze 상태에서 백그라운드 즉시 전송 및 재시도 시 `AndroidKeystoreSecretBox` 캐시 히트 및 기기 잠금 해제 후 키 무효화 동작 확인.
3. **잠금화면 민감 알림 숨김(2-1.6)**: 잠금화면 알림 내용 숨김 설정 활성화 시 다양한 OEM(Samsung One UI / Pixel)에서 `visibility == VISIBILITY_PRIVATE`·`publicVersion` 조합이 본문 노출 없이 `hiddenByOs=true`로 기록되는지 확인.
4. **워치독·재바인딩·Doze 즉시 전송(2-1.8, 2-2.12)**: 프로세스 재시작 및 Doze 복귀 시 `WatchdogWorker`가 정상 연결을 끊지 않는지, 일반 깨어있는 상태에서 리스너 1차 즉시 전송 지연이 체감상 즉시 수준인지 및 실패 시 WorkManager 백오프 인계가 정상 동작하는지 확인.
5. **실배터리·발열 모니터링**: 24시간 이상 실사용 중 배터리 사용량·백그라운드 깨움 횟수(Battery Historian / 시스템 배터리 통계) 및 `MaintenanceWorker` 일일 실행 후 DB 크기 안정화 확인.
