# StudyProve

공부하면서 만든 AI 도구 모음입니다. 강의·영상을 보고 배운 것을 내 클로드에 실제로 적용해 보고, 공부 자체를 돕는 도구도 만듭니다.

| 폴더 | 무엇 | 상태 |
|---|---|---|
| [`claude-office/`](claude-office/) | **클로드 오피스** — Claude Code 플러그인. 업무 매뉴얼 · 비서 인터뷰 · 직원(서브에이전트) · 복사본 작업 · 쉬운 말 보고 · '다시'가 매뉴얼에 쌓이는 구조 | v1.0 (검사기 통과, 실사용 측정 전) |
| [`StudyProbe/`](StudyProbe/) | **StudyProbe** — 안드로이드에서 유튜브 강의를 같이 보며 초보자 해설·번역·압축 노트를 만들어 주는 떠 있는 위젯 앱 | 0.6 (S23 울트라에서 해설·압축 노트 확인 · 사용량 기록 · Gemini 무료 등급 선택 · 사용자 종류별 키 안내) |
| [`docs/`](docs/) | 분석 노트 (영상 분석, 유료 강의 내용 추정, TEAMAG와 비교), [StudyProbe 설계서](docs/StudyProbe_설계서.md) | |

## 클로드 오피스 설치

Claude Code에서:

```
/plugin marketplace add shingum08/StudyAG
/plugin install office@studyag
```

자세한 사용법: [`claude-office/office/README.md`](claude-office/office/README.md)

## 원칙

- 같은 일을 클로드와 1:1로 할 때보다 **사용량은 1.3배 이내, 품질은 같거나 높게.** 넘으면 끄거나 고친다 (TEAMAG에서 배운 기준).
- 만드는 건 한 명이 깊게 · 검증은 싸게 · 확인할 수 있는 건 AI 없이.
- 키·비밀번호는 저장소에 올리지 않는다. 이 저장소는 공개다.
