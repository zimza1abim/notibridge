# NotiBridge 테마·UI/UX 개혁 보고 (2차)

- 브랜치: `feat/notibridge` (1차 기준점 `96b0196` 위 10개 코드·리소스 커밋 + 본 문서 커밋)
- 근거 문서: `docs/REVIEW-2026-12-07.md` §2-4, §3, §4
- 최종 검증:
  - `./gradlew :core:test --rerun` — **40/40 통과** (실패 0, 오류 0, 건너뜀 0)
  - `./gradlew :app:assembleDebug :app:testDebugUnitTest --rerun` — **빌드 성공, 24/24 통과** (실패 0, 오류 0, 건너뜀 0)
  - 전체 **64/64 통과** (기존 테스트 수정 없음, 신규 단위·Robolectric 테스트 5건 추가)

---

## A. 조작과 상태 (요구 1–5)

### 무엇을 바꿨나
1. **전역 `BackHandler` 및 `rememberSaveable` 스택** (`4c35570`, `0756cbf`):
   - `ui/Chrome.kt`에 `Screen.encode()`/`Screen.decode()` 및 `ScreenStackSaver` 도입. `MainActivity`가 `rememberSaveable(saver = ScreenStackSaver)`로 스택을 보존하고 `BackHandler(enabled = stack.size > 1)`로 뒤로가기를 처리.
   - `OnboardingScreen`도 `rememberSaveable` 단계 상태와 `BackHandler(enabled = step > 1)` 적용.
   - `WebhookEditor`, `RuleEditScreen`, `AppsScreen`, `ActivityDetailScreen`의 스칼라 입력 상태에 `rememberSaveable`과 `LaunchedEffect(id)` 적용(Composition 중 부수효과 제거).
2. **탭 순환 텍스트 10곳을 명시적 컨트롤로 전면 교체** (`aebf083`, `e9202b8`, `8c1a073`, `4923d5b`):
   - `SettingsScreen` 3곳(화면 테마, 본문 보관 기간, 재시도 횟수) → `NbRadioSheetPicker`(`ModalBottomSheet` + `RadioButton`, `Role.RadioButton`).
   - `AppsScreen` 1곳(앱 역할 General/SMS/RCS) → `NbRadioSheetPicker`.
   - `WebhookEditor` 2곳(프리셋 Custom/Grok Bot, HTTP 메서드 POST/PUT/PATCH) → `NbSegmentedSelector`(`SingleChoiceSegmentedButtonRow`).
   - `RuleEditScreen` 5곳(적용 범위, OTP 처리 → `NbSegmentedSelector`; 대상 웹훅, 조건 필드, 조건 연산자 → `NbDropdownField`/`ExposedDropdownMenuBox`).
3. **규칙·조건 삭제, 삭제 확인, 숫자 키패드, 정규식 저장 검증** (`8c1a073`, `4923d5b`):
   - 조건별 `Remove condition`, OR 그룹별 `Remove Or group`, 헤더별 `Remove header` 추가.
   - 규칙 삭제·웹훅 삭제 모두 `NbConfirmDialog`(`AlertDialog`) 확인 후 삭제.
   - 우선순위·쿨다운·대기시간·시간당 상한·전송 간격·타임아웃에 `KeyboardType.Number`, URL에 `KeyboardType.Uri` + `autoCorrectEnabled = false` + `KeyboardCapitalization.None` 적용.
   - 규칙 저장 시 `SafeRegex.validate` 유지 및 `maskJson` 보존.
4. **버튼 위계 분리 및 `TestConnectionResult` sealed 타입** (`aebf083`, `8c1a073`):
   - `Send test`·`Test with recent notifications`는 `NbOutlinedButton`, `Save`·`Start`는 채워진 `NbButton`으로 위계 분리.
   - `note.startsWith("Success")` 문자열 판정을 제거하고 `sealed interface TestConnectionResult` (`Idle` / `Running` / `Success` / `Failure`) 도입.
5. **비밀키 보기/숨기기 토글 및 `imePadding`** (`aebf083`, `4c35570`):
   - `NbField(secret = true)`에 `Show`/`Hide` 토글 버튼 내장.
   - `MainActivity` 루트에 `windowInsetsPadding(WindowInsets.systemBars).imePadding()` 적용.

### 왜
- 뒤로가기 부재와 `remember` 스택 때문에 어떤 화면에서든 제스처 한 번에 앱이 닫히고 회전·테마 전환 시 작성 중인 규칙·웹훅 입력이 소실되었음.
- 탭 순환 텍스트는 현재 선택 외 후보를 알 수 없고 접근성 Role이 없었으며, 문자열 prefix 기반 테스트 판정은 한국어 번역 시 즉시 깨지는 구조였음.

### 스크린샷 없이 확인 가능한 근거
- `NavigationAndSecurityTest.screenEncodeDecodeRoundTripsAllVariants` — 14개 `Screen` 변형 직렬화 왕복 검증.
- `WebhookClientTest.testConnectionResultClassifiesWithoutEnglishPrefixMatching` — HTTP 200/204/401/400/network의 `Success`/`Failure` 판정 검증.
- 정적 코드 확인: `Op.next()`, `Field.next()`, `startsWith("Success")`, `rules_cycle` 전부 삭제.

### 기기에서만 확인 가능한 것
- 시스템 제스처 뒤로가기, 화면 회전·다크모드 전환 후 입력 보존, 키보드 표시 시 하단 입력란·저장 버튼 스크롤 가시성, TalkBack에서 `Role.Button`/`Role.Switch`/`Role.RadioButton` 낭독 품질.

---

## B. 목록과 성능 (요구 6–9)

### 무엇을 바꿨나
6. **전 목록 `LazyColumn` 전환 + 앱 아이콘 표시** (`0756cbf`, `e9202b8`, `8c1a073`, `4923d5b`):
   - `ActivityScreen`, `AppsScreen`, `DestinationsScreen`, `RulesScreen` 모두 `LazyColumn` + 안정적인 `key`로 교체.
   - `AppsScreen`에 36dp 런처 아이콘(`Drawable.toBitmap().asImageBitmap()`) 표시 및 폴백 이니셜 배지 추가.
7. **메인 스레드 IO 전면 제거** (`cf9b7b3`, `0756cbf`, `e9202b8`):
   - `SettingsStore.init`의 `runBlocking` 제거(`MainActivity`가 첫 Flow 방출까지 paper 배경 대기).
   - `NotifListener.onListenerConnected`/`Disconnected`의 `runBlocking`을 `executor`로 이동하고 `onDestroy()`에서 `executor.shutdown()`.
   - `AppsScreen`의 `loadInstalled(context)` + 아이콘 변환을 `Dispatchers.IO`로 이동(로딩 스피너 표시).
   - `ActivityScreen`과 `ActivityDetailScreen`의 AES-GCM 복호화를 `Dispatchers.Default`로 이동.
8. **활동 화면 쿼리·조회·시간 갱신 개선** (`cf9b7b3`, `0756cbf`):
   - `BridgeDao.observeEventsWithStatus()` 단일 `LEFT JOIN` 집계 쿼리로 행당 최대 200개였던 `activityKind()` Room Flow 옵저버 제거.
   - `ActivityDetailScreen`이 `dao.event(id)`로 직접 조회(200건 제한 우회).
   - `ActivityScreen`·`HomeScreen`에서 30초 주기 `now` 갱신으로 상대 시간 자동 업데이트.
9. **웹훅 다중 추가·삭제 경로** (`0756cbf`, `8c1a073`):
   - `openWebhook()`이 웹훅이 1개 이상이면 항상 목록(`Screen.Destinations`)을 열어 2개 이상 추가(`Add webhook`) 및 편집/삭제에 접근 가능.
   - `WebhookEditor`에 확인 다이얼로그 포함 `Delete webhook`(`dao.deleteDestination`) 추가.

### 왜
- 설치 앱 300+개 로딩, 200건 AES-GCM 복호화, 200개 개별 Flow 구독, `Application.onCreate`/`NotifListener`의 `runBlocking`이 모두 메인 스레드 프레임 드랍·ANR을 유발했고, 웹훅이 1개일 때 추가·삭제할 경로가 막혀 있었음.

### 스크린샷 없이 확인 가능한 근거
- `ActivityQueryTest.observeEventsWithStatusResolvesAllDeliveryStatesInSingleJoin` — `sent`/`failed`/`pending`/`summary`/`filtered` 단일 JOIN 집계 검증.
- `ActivityQueryTest.directEventLookupReadsOlderThanTwoHundredLimit` — 205건 삽입 후 목록 200건 제한 밖의 `ev-0` 직접 조회 검증.
- 정적 코드 확인: `activityKind()` 삭제, `SettingsStore`·`NotifListener` 메인 스레드 `runBlocking` 0건, 4개 목록 화면 모두 `LazyColumn` 사용.

### 기기에서만 확인 가능한 것
- 앱 300개 이상 설치된 Samsung 기기에서 앱 선택 화면 진입·스크롤 프레임(Jank) 및 아이콘 로딩 체감 속도, 활동 200건 이상 스크롤 시 부드러움.

---

## C. 테마와 브랜드 (요구 10–14)

### 무엇을 바꿨나
10. **시스템 기본 테마 및 스플래시** (`f7d54bd`):
    - `BridgeSettings.theme` 기본값을 `THEME_SYSTEM`으로 변경.
    - `values/themes.xml`(라이트 `#F6F3EC`)과 `values-night/themes.xml`(다크 `#0B0B0B`) 분리 및 `android:windowSplashScreenBackground`·`android:windowSplashScreenAnimatedIcon` 지정으로 라이트 모드 실행 시 검은 화면 번쩍임 제거.
11. **라이트 모드 브랜드 노랑 액센트 유지** (`f7d54bd`, `aebf083`, `0756cbf`):
    - `NbColors.accentBorder` 추가. `NbStatusPill`, 홈 활성 `MetricTile`, `NbSegmentedSelector` 선택 상태, `NbSwitch`, `LineFlower` 모두 다크·라이트 양쪽에서 `#F3E27A` 노랑 면 + 검은 글자/테두리 규칙을 일관 적용.
12. **실제 런처·상태바 아이콘 + Android 13 monochrome 레이어** (`f7d54bd`):
    - `ic_launcher_fg.xml`, `ic_launcher_mono.xml`, `ic_stat.xml`을 사각형 placeholder에서 알림 카드 + 전달 화살표 벡터로 교체하고 `mipmap-anydpi-v26/ic_launcher.xml`에 `<monochrome>` 레이어 추가.
13. **여백 토큰, 구분선 통일, 접근성 Role 및 행 전체 스위치 토글** (`f7d54bd`, `aebf083`, `0756cbf`, `e9202b8`, `8c1a073`, `4923d5b`):
    - `NbSpacing` (`xs=4`, `sm=8`, `md=12`, `lg=16`, `xl=24`, `xxl=32`, `screenHorizontal=24`) 도입.
    - 전 목록·설정·진단·홈 링크에 `NbDivider` 통일 적용.
    - `NbSwitchRow`(`Modifier.toggleable(role = Role.Switch)`)로 라벨 탭 토글 통일, 모든 클릭 텍스트·행에 `Role.Button`/`Role.RadioButton`과 `onClickLabel` 부여.
14. **`FLAG_SECURE` 적용 기준 명시** (`4c35570`):
    - `Screen.requiresSecureFlag()`로 알림 본문·웹훅 URL/키/헤더가 노출되는 모든 화면(`Activity`, `ActivityDetail`, `RuleEdit`, `Destinations`, `DestinationEdit`, `Onboarding`) 보호.

### 왜
- 라이트 모드에서 검은 스플래시 번쩍임과 노랑 액센트 소실로 두 테마가 다른 앱처럼 보였고, 웹훅 URL(토큰 포함 가능) 화면이 `FLAG_SECURE`에서 누락돼 있었음.

### 스크린샷 없이 확인 가능한 근거
- `NavigationAndSecurityTest.secureFlagProtectsNotificationAndWebhookSecretScreens` — 12개 화면의 `FLAG_SECURE` 정책 전수 검증.
- 리소스 확인: `values/themes.xml` + `values-night/themes.xml` + `ic_launcher_mono.xml` + `NbSpacing` 토큰 적용.

### 기기에서만 확인 가능한 것
- One UI 라이트/다크 전환 시 스플래시·상태바·내비게이션바 색 일치 여부, Android 13+ 테마 아이콘(Monochrome) 적용 모습, 최근 앱 화면에서 `FLAG_SECURE` 가림 동작, 폰트 200% 스케일 레이아웃.

---

## D. 정보 구조와 카피 (요구 15–18)

### 무엇을 바꿨나
15. **홈 상태 대시보드 재구성** (`0756cbf`):
    - 오늘(`observeSentSince`), 대기(`observePending`), 실패(`observeDead`) 3개 지표 타일(`MetricStyle` 32sp Bold) 배치.
    - 미연결·웹훅 미설정·실패 발생 시 `View diagnostics`(`home_diag`) 버튼 즉시 노출.
    - `"Lost"` → `"Not connected"`, 숨김 힌트 닫기(`Got it` → `setHiddenHintShown()`) 연결.
16. **용어 통일 및 프리셋 분리** (`8c1a073`, `6b83f4e`):
    - `Webhook`, `Activity`, `Apps`, `Key`, `Summary`, `SMS`로 용어 통일(`destination`/`Log`/`Bundle`/`Message (SMS)` 혼용 제거).
    - Grok Bot 문구를 일반 설명에서 제거하고 웹훅 편집기의 `Preset` (`Custom` / `Grok Bot`)으로 분리.
17. **규칙 vs 웹훅 쿨다운 문구 구분** (`6b83f4e`, `8e692b2`):
    - 규칙: `Cooldown (sec) — drops repeat matches` / `쿨다운(초) — 이 시간 안의 반복 알림 버림`.
    - 웹훅: `Send interval (sec) — delays next send` / `전송 간격(초) — 다음 전송을 지연(버리지 않음)`.
18. **`values-ko` 한국어 리소스, 미사용 문자열 67개 정리, README 현행화** (`6b83f4e`, `8e692b2`):
    - `values/strings.xml`에서 미사용 문자열 67개 제거(223/223 전건 코드 참조 확인).
    - `values-ko/strings.xml`에 223개 키 1:1 한국어 번역 추가(키·포맷 지정자 `%1$s`/`%1$d` 일치 자동 검증).
    - `README.md`를 실제 3단계 온보딩, 시스템 기본 테마, 영·한 지원, 홈 대시보드, 프리셋, 쿨다운 동작에 맞춰 현행화.

### 왜
- 홈에 지표와 진단 진입점이 없어 사용자가 전송 실패 원인을 찾기 어려웠고, 같은 "cooldown"이 규칙(버림)과 웹훅(지연)에서 반대로 동작해 데이터 손실 오해가 생겼으며, 한국 사용자 대상 앱에 한국어 리소스가 없었음.

### 스크린샷 없이 확인 가능한 근거
- 스크립트 검증: `values/strings.xml` 223/223 사용(미사용 0), `values-ko/strings.xml` 223/223 키·포맷 지정자 100% 일치.

### 기기에서만 확인 가능한 것
- 한국어 시스템 로케일에서 Pretendard 폰트 렌더링, 3열 지표 타일·세그먼트 버튼의 한국어 줄바꿈·잘림 여부.
