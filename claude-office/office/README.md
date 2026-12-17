# 클로드 오피스 (Claude Code 플러그인)

클로드에게 매번 처음부터 설명하지 않도록, 프롬프트 대신 **구조**를 만들어 주는 플러그인입니다.
업무 매뉴얼, 비서 인터뷰, 직원(서브에이전트), 복사본 작업(git worktree), 쉬운 말 보고, 그리고 '다시'를 누를 때 그 이유가 매뉴얼에 쌓이는 흐름이 들어 있습니다.

## 설치 (Windows · macOS 공통, Claude Code 안에서)

1. Claude Code에서:
   ```
   /plugin marketplace add shingum08/StudyAG
   /plugin install office@studyag
   ```
2. Claude Code를 다시 시작합니다.

필요한 것: Claude Code, git (Windows는 Git for Windows — Claude Code 설치 때 이미 있어요).

## 쓰는 법

| 명령 | 하는 일 |
|---|---|
| `/office:start` | 비서 인터뷰(딱 2가지) → 업무 매뉴얼 → 직원 추천 |
| `/office:hire` | 코드와 매뉴얼을 보고 직원·전문 검사관을 다시 뽑기 |
| `/office:ask 요청 한 줄` | 기획자가 묻고 → 개발자가 복사본에서 만들고 → 검사관이 기준 어긴 걸 잡고 → 쉬운 말로 보고 |
| `/office:redo 번호 이유` | 이유가 매뉴얼 한 줄이 되고, 같은 복사본에서 다시 고침 |
| `/office:approve 번호` | 대표 결재 → 원본에 합치기 |
| `/office:manual` | 업무 매뉴얼 보기·고치기·빼기·더하기 |
| `/office:status` | 직원 수·일하는 중·매뉴얼 줄 수, 사무실 화면(.office/office.html) 다시 그리기 |

## 들어 있는 것

```
office/
  .claude-plugin/plugin.json
  commands/   start · hire · ask · redo · approve · manual · status
  agents/     planner(기획실) · developer(개발자) · code-reviewer · qa-engineer
  skills/office-workflow/
    SKILL.md            운영 규칙 (매뉴얼 형식, 처리 순서, 보고 규칙)
    templates/          report.md · card.md · inspector.md · office.html
  hooks/      원본 보호 훅 — 결재 전에는 원본 코드를 못 고치게 막음
```

## 안전 장치

- 직원은 `.office/copies/번호` 복사본에서만 일합니다. 원본은 `/office:approve` 로만 바뀝니다.
- 원본 보호는 훅이 강제합니다(Edit/Write 도구 기준). 잠시 끄려면 `.office/settings.json` 의 `protect_original` 을 `false` 로.
- 훅은 Bash로 파일을 바꾸는 것까지는 막지 못합니다. 그 부분은 직원 지침(안전 규칙 S1·S2)이 지킵니다.
