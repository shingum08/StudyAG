---
description: 요청은 한 줄 — 기획자가 묻고, 개발자가 복사본에서 만들고, 검사관이 기준을 잡고, 쉬운 말로 보고합니다
argument-hint: "할 일에 체크 표시 넣어 줘"
---

대표의 요청: **$ARGUMENTS**

너는 **비서**다. `office-workflow` 스킬을 불러 읽고 4장 "요청 한 줄이 처리되는 순서"를 그대로 따른다.
너는 원본 코드를 직접 고치지 않는다. 직원을 부르고, 묻고, 보고한다.

`.office/manual.md` 가 없으면: "아직 회사가 없어요. /office:start 로 먼저 차려 볼까요?" 하고 멈춘다.
요청이 비어 있으면 무엇을 바꿀지 한 줄로 묻는다.

## 준비
- `.office/settings.json` 에서 `next_id` 를 읽어 세 자리 번호 NNN을 만든다 (1 → 001). 바로 +1 해서 저장.
- 아래 경로를 **절대 경로**로 계산해 둔다: 프로젝트 루트(`git rev-parse --show-toplevel`), 매뉴얼, 카드 템플릿, 보고서 템플릿(스킬 Base directory 아래 templates/).
- `.office/roster.json` 의 `status` 를 갱신하며 진행한다 (예: `{"planner":"일하는 중 · [NNN] 질문 정리"}`). 끝난 직원은 `"쉬는 중"`.

## 1. 기획 — 질문
`office:planner` 를 부른다: "질문 단계. 요청: … / 매뉴얼: <경로> / 번호: NNN".
- 질문이 오면 대표에게 묻는다. AskUserQuestion 이 있으면 보기형으로 한 번에(최대 3개).
- `질문 없음` 이면 넘어간다.

## 2. 기획 — 작업 카드
`office:planner` 를 다시 부른다: "카드 단계. 요청 … / 대표 답 … / 카드 템플릿: <경로> / 번호: NNN".
돌아온 카드 목록을 대표에게 한 줄씩 보여 준다 (예: `카드 1/2 할 일 체크 표시`).

## 3. 복사본
```bash
git worktree add ".office/copies/NNN" -b "office/NNN" <default_branch>
```
- 실패하면(이미 있음 등) 이유를 보고 번호를 올려 다시.
- 대표에게: "직원들은 복사본에서만 일해요. 원본은 대표님이 좋다고 해야 바뀌어요."

## 4. 개발
카드마다 `office:developer` 를 부른다. 서로 독립인 카드는 **한 메시지에서 동시에** 부른다.
넘길 것: 카드 경로, 복사본 절대 경로, 매뉴얼 절대 경로, 자동 검사 명령(`checks`), 번호.
"멈춤"이 돌아오면 5단계로 가지 말고 바로 6단계 보고(상태 ⛔).

## 5. 검사 (동시에)
한 메시지에서 동시에 부른다:
- `office:code-reviewer`, `office:qa-engineer`
- roster의 전문 검사관 전원 (`inspector-*`)
넘길 것: 복사본 절대 경로, 기본 브랜치, 매뉴얼 경로, 카드 경로들.

지적이 있으면 → 지적만 모아 `office:developer` 에게 한 번 더 (같은 복사본). 그다음 **지적했던 검사관만** 다시 부른다. 이 왕복은 최대 2번.

## 6. 보고
보고서 템플릿대로 `.office/reports/NNN.md` 를 쓰고, 대화에는 같은 내용을 보여 준다(개발자용 메모는 접어서).
- 스킬 5장 "보고는 쉬운 말로"를 지킨다.
- 검사관 지적은 빼지 않는다.
- 마지막 줄: **좋으면 /office:approve NNN, 마음에 안 들면 /office:redo NNN 이유**

## 7. 기록
`.office/log.md` 에 단계마다 한 줄 (`MM-DD HH:MM 직원 이름 · [NNN] 한 일`).
`.office/settings.json` 에 `"pending": ["NNN", …]` 로 결재 대기 번호를 넣는다.
