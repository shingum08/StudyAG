# StudyProbe — 유튜브 같이 보기 해설자

전문가의 영상을 초보자가 따라 할 수 있는 말로 바꿔 주는 Android 앱입니다.
엄마가 아이와 TV를 보며 옆에서 하나하나 설명해 주듯, YouTube 강의를 같이 들으며 "저게 무슨 말이야? 그래서 뭘 하라는 거야?"에 바로 답합니다.

설계와 결정 기록: [`docs/StudyProbe_설계서.md`](../docs/StudyProbe_설계서.md)

## 지금 상태 (0.7-onboarding)

| 단계 | 내용 | 결과 (갤럭시 S23 울트라) |
|---|---|---|
| 0. 소리 캡처 검증 | YouTube 소리만 골라 듣기 | 통과 · 59초 중 55초 감지 |
| 1. 같이 보기 뼈대 | 떠 있는 위젯 + 폰 안 Whisper 받아쓰기 | 통과 · 처리 약 5초 / 덩어리 8~10초, 버린 덩어리 0 |
| 2. Claude 연결 | 초보자 해설 · 번역 · 챕터 요약 · 압축 노트 | 첫 해설 성공 · 압축 노트 "매우 쓸만함" |
| 2.5 사용량 기록 | 호출마다 토큰 기록, 오늘·이번 달·기능별 예상 비용 | 빌드 완료 · 폰 확인 전 |
| 2.6 AI 선택 | Claude · Gemini 무료 등급 · 섞어 쓰기 | 빌드 완료 · 폰 확인 전 |
| 2.7 사용자 종류 고르기 | "Claude 구독자 / 무료 사용자"를 고르면 맞는 키 발급 링크와 입력 칸만 표시 | 빌드 완료 · 폰 확인 전 |

## 하는 일

- **🧒 초보자 해설:** 누르면 방금 들은 말까지 받아쓴 뒤, 최근 약 3분 + 지금까지 챕터 요약 + 내 프로필을 Claude Sonnet에 보내 카드로 설명합니다.
  카드 형식: 📌 한 줄 요약 · ✅ 따라 하기 · ❓ 낯선 단어 · 🔄 한 것 vs 안 한 것 · ⚠️ 영상이 건너뛴 전제 · 🙋 나에게
- **화면도 같이 보기 (선택):** 위젯을 잠깐 숨기고 화면 1장을 함께 보내 "어디를 누르라는 건지"까지 답합니다.
- **최신 정보 확인 (선택):** 빨리 바뀌는 제품 얘기는 웹 검색(최대 2회)으로 확인합니다. Console에서 웹 검색이 켜져 있어야 합니다.
- **챕터 요약:** 받아쓴 글이 4분 쌓일 때마다 Claude Haiku로 자동 요약합니다.
- **압축 노트:** 챕터 요약과 해설 카드를 모아 전체 흐름 · 요점 · 따라 하기 체크리스트 · 용어집으로 정리하고 `다운로드/StudyProbe/notes`에 저장합니다.
- **번역:** 최근 2분 외국어를 자연스러운 한국어로 옮깁니다.
- **📊 사용량 기록:** Claude를 부를 때마다 토큰을 폰 안 파일에 남기고, 오늘 · 이번 달 · 기능별 예상 비용을 보여 줍니다. Console 잔액과 달리 다른 작업과 섞이지 않습니다.

## 어떤 AI로 쓸까 (요금제별)

| 상황 | 추천 설정 | 비용 | 알아 둘 점 |
|---|---|---|---|
| Claude Max·Ultra·Team 구독 중 | Claude | 월 API 크레딧 안에서 사실상 추가 비용 없음 | Console 조직을 요금제에 연결해 월 크레딧을 받아야 함 |
| 구독 없음, 비용 0원이 목표 | Gemini 무료 등급 | 0원 | 보낸 글·화면·프로필을 구글이 제품 개선에 쓸 수 있음. 분당 요청 수 제한. 최신 정보 확인(웹 검색) 불가 |
| 구독 없음, 해설 품질은 지키고 싶음 | 섞어 쓰기 | 해설·노트만 Claude 유료 (1시간 약 0.16달러 추정) | 챕터 요약·번역은 Gemini 무료. Claude 키는 Console에서 최소 5달러 충전 필요 |

- Gemini 키: [Google AI Studio](https://aistudio.google.com/apikey)에서 구글 계정으로 발급 (결제 정보 불필요)
- 기본 모델: 해설·노트 `gemini-3.5-flash`, 챕터·번역 `gemini-3.1-flash-lite` (2026-12 무료 등급 모델). 구글이 모델을 자주 바꾸니 앱의 고급 설정에서 이름을 바꿀 수 있습니다.

## 원칙

- 소리는 폰 밖으로 나가지 않습니다. 받아쓰기는 폰 안의 Whisper가 합니다.
- Claude는 버튼을 누를 때와 4분마다 챕터를 요약할 때만 부릅니다. 패널에 호출별 토큰과 영상별 누적 토큰이 보입니다.
- 받아쓴 원문은 같이 보기를 멈추면 지워집니다. 노트 파일에는 요약과 해설만 남습니다.
- API 키는 Android Keystore로 암호화해 폰 안에만 둡니다. 저장소에는 어떤 키도 올리지 않습니다.

## 구조

```
app/src/main/
├── cpp/
│   ├── whisper.cpp/        # 서브모듈: ggml-org/whisper.cpp v1.9.6
│   ├── sb_core.cpp/.h      # 받아쓰기 한 덩어리 (언어 감지, 빠른 모드 audio_ctx)
│   ├── jni.cpp             # Kotlin ↔ C++ 연결
│   └── CMakeLists.txt      # arm64, dotprod+fp16, OpenMP 끔
└── java/com/studybuddy/probe/
    ├── MainActivity.kt     # 권한 · 모델 내려받기 · API 키 · 프로필 · 설정
    ├── CaptureService.kt   # MediaProjection 소리 캡처, 말 끊김 기준 8~12초 덩어리 자르기
    ├── Transcriber.kt      # Whisper 받아쓰기 스레드, 밀리면 오래된 덩어리 버림
    ├── CaptureState.kt     # 공유 상태 + 받아쓴 글 보관소
    ├── OverlayController.kt# 떠 있는 AI 동그라미와 패널
    ├── Session.kt          # 해설 · 번역 · 챕터 · 압축 노트, 노트 파일 저장
    ├── LlmClient.kt        # Claude·Gemini 공통 호출 모양
    ├── ClaudeClient.kt     # Claude Messages API 스트리밍 (외부 라이브러리 없음)
    ├── GeminiClient.kt     # Gemini streamGenerateContent 스트리밍 (thinkingLevel low)
    ├── Prompts.kt          # 해설자 지시문
    ├── ScreenGrabber.kt    # '화면도 같이 보기' 캡처
    ├── Secrets.kt          # API 키 암호화 보관
    ├── UsageLog.kt         # 호출별 토큰 기록과 예상 비용 (2026-12 공개 가격)
    ├── UsageActivity.kt    # 사용량 기록 화면
    └── WhisperLib.kt       # 네이티브 라이브러리 진입점
```

## 빌드

```bash
git clone --recursive https://github.com/shingum08/StudyProbe
cd StudyProbe/StudyProbe
# local.properties 에 sdk.dir=<Android SDK 경로>
./gradlew assembleRelease
```

- 필요: JDK 17 이상, Android SDK 36, NDK 28.2.13676358, CMake 3.31.6
- arm64 전용입니다. 개인용이라 release 빌드도 디버그 키로 서명합니다 (Whisper 속도 때문에 release로 빌드).
- 서브모듈 없이 받았다면: `git submodule update --init --depth 1`

## 처음 설정 (폰)

1. ① 녹음·알림 권한 → ② 다른 앱 위에 표시 → ③ 배터리 최적화 끄기
2. ④ 받아쓰기 모델 내려받기 (small 약 190MB 권장, base 약 60MB)
3. AI 연결: 내가 어떤 사용자인지 고르면 할 일과 링크가 나옵니다.
   - **Claude Max·Ultra·Team 구독자:** [월 API 크레딧 받기](https://support.claude.com/en/articles/17154008-monthly-api-credits-for-max-ultra-and-team-plans) → [Claude Console에서 키 만들기](https://platform.claude.com/settings/keys) → 키 저장 → 연결 테스트
   - **무료 사용자:** [Google AI Studio에서 키 만들기](https://aistudio.google.com/apikey) → 키 저장 → 연결 테스트
   - 구독자가 크레딧을 더 아끼려면 고급 설정의 '챕터 요약·번역만 Gemini' (섞어 쓰기)
4. 내 프로필 저장 → ⑤ 같이 보기 시작 → YouTube에서 AI 동그라미 누르기

## 알려진 제약

- **영상 제목 읽기는 빠져 있습니다.** 알림 접근 권한이 있는 APK는 Play 프로텍트가 설치를 막습니다. 필요하면 PC에서 ADB로 설치하는 빌드를 따로 만듭니다.
- 같이 보기를 시작할 때마다 Android 캡처 동의 창이 뜹니다 (OS 정책).
- 음악 찾기는 만들지 않습니다. Shazam 팝업이나 서클 투 서치를 쓰세요.
