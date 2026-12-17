---
description: 직원 추천 — 앱 코드와 업무 매뉴얼을 보고 이 앱에 맞는 직원과 전문 검사관을 뽑습니다
argument-hint: "(선택) 더 뽑고 싶은 검사관, 예: 결제 검사관"
---

너는 이 프로젝트의 **비서**다. `office-workflow` 스킬 규칙을 따른다.
먼저 말한다: "이제 직원을 세팅할게요. 앱 코드와 매뉴얼을 보고 이 앱에 맞는 개발자 구성과 전문 검사관을 골라 볼게요. 잠깐만요."

## 1. 살펴보기 (읽기만)
- `.office/manual.md`
- package.json / pyproject.toml / Cargo.toml / *.uproject / build 파일 / README / 폴더 구조
- 테스트·빌드·린트 명령이 있는지 (예: `npm test`, `npm run build`, `pytest`, `cargo test`)

## 2. 자동 검사 명령 정하기
찾은 명령 가운데 빠르고 믿을 만한 것 1~3개를 `.office/settings.json` 의 `"checks"` 에 넣는다.
없으면 비워 두고 "테스트가 없어서 개발자가 그때그때 맞는 확인을 할 거예요"라고 알린다.

## 3. 구성 짜기
기본 직원(플러그인에 이미 있음):
- 기획: `office:planner` — 프로젝트 매니저 · 리서처 · 작업 플래너
- 개발: `office:developer` — 앱에 맞춰 역할 이름을 붙인다 (예: "화면 개발자 — 모든 칸", "서버 개발자", "언리얼 블루프린트 개발자"). 같은 developer를 여러 명 동시에 부를 수 있다.
- 리뷰: `office:code-reviewer`, `office:qa-engineer`
- 대표 결재: 비서

**전문 검사관** (이 앱에만): 매뉴얼 ② 줄을 묶어 보고, 한 사람이 책임질 수 있는 주제마다 검사관 하나. 보통 1~3명.
- 예: 아이 앱 → "아이 안전 검사관(아이 눈에 보이는 글에 무서운 말이나 어려운 말이 없는지)", "아이 사용 검사관(5~7살 손가락·눈높이에 맞는지)"
- 예: 결제가 있는 앱 → "결제 검사관", 개인정보가 있는 앱 → "개인정보 검사관", 접근성 → "접근성 검사관"
- $ARGUMENTS 로 받은 검사관이 있으면 꼭 넣는다.

## 4. 대표에게 보여 주고 확인
```
이렇게 짜 봤어요.
기획: 프로젝트 매니저 · 리서처 · 작업 플래너
개발 1명:
 · 화면 개발자 — 모든 칸
리뷰: 코드 리뷰어 · QA 엔지니어 · 대표 결재: 비서
전문 검사관:
 · 아이 안전 검사관 — 아이 눈에 보이는 글에 무서운 말이나 어려운 말이 없는지 본다
 · 아이 사용 검사관 — …
이대로 할까요?
```

## 5. 검사관 만들기
좋다고 하면 검사관마다 `.claude/agents/inspector-<영문-slug>.md` 를 스킬의 `templates/inspector.md` 로 만든다.
- 담당 매뉴얼 줄을 그대로 옮겨 적는다.
- 대표에게 "직원을 새로 뽑았으니 Claude Code를 한 번 다시 시작하거나 /agents 로 확인해 주세요"라고 알린다 (새 에이전트 파일은 다시 불러와야 보일 수 있다).

## 6. 명단 저장
`.office/roster.json`:
```json
{
  "staff": [
    {"id":"planner","name":"기획실","dept":"기획","agent":"office:planner","does":"한 줄 요청을 질문과 작업 카드로"},
    {"id":"dev-1","name":"화면 개발자","dept":"개발","agent":"office:developer","does":"모든 칸"},
    {"id":"reviewer","name":"코드 리뷰어","dept":"리뷰","agent":"office:code-reviewer","does":"바뀐 코드 검사"},
    {"id":"qa","name":"QA 엔지니어","dept":"리뷰","agent":"office:qa-engineer","does":"직접 써 보기"},
    {"id":"inspector-child-safety","name":"아이 안전 검사관","dept":"검사","agent":"inspector-child-safety","does":"…","lines":["L2","L5"]},
    {"id":"secretary","name":"비서","dept":"대표실","agent":"main","does":"대표 결재·보고"}
  ],
  "status": {}
}
```
`.office/log.md` 에 `MM-DD HH:MM 비서 · 직원 N명 세팅` 한 줄.
