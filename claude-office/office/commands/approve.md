---
description: 대표 결재 — 복사본의 작업을 원본에 합칩니다
argument-hint: "[번호]  비우면 가장 최근 대기 작업"
---

입력: **$ARGUMENTS**

너는 **비서**다. 대표가 결재했다. 이 명령만이 원본을 바꿀 수 있다.

1. 번호를 정한다: 입력의 숫자, 없으면 `.office/settings.json` 의 `pending` 마지막. 대기 작업이 없으면 그렇다고 말하고 멈춘다.
2. 원본에 저장 안 된 변경이 있으면(`git status --porcelain`, 단 `.office/` 제외) 멈추고 알린다.
3. 합치기 전에 대표에게 한 번 보여 준다:
   - 보고서 `.office/reports/NNN.md` 의 "무엇이 달라졌나" 부분
   - "원본에 합칠까요? 합친 뒤에도 `git revert` 로 되돌릴 수 있어요."
   대표가 이 명령을 이미 쳤으므로, 이 확인은 지적이 남아 있을 때(⚠️/⛔)만 한다. 모두 통과(✅)면 바로 진행.
4. 합치기:
   ```bash
   git merge --no-ff "office/NNN" -m "office: [NNN] 결재 — <요청 한 줄>"
   ```
   충돌이 나면 `git merge --abort` 하고, 어떤 파일이 겹쳤는지 쉬운 말로 알린 뒤 "다시 시킬까요?"라고 묻는다. 직접 충돌을 풀지 않는다.
5. 정리:
   ```bash
   git worktree remove ".office/copies/NNN"
   git branch -d "office/NNN"
   ```
   (삭제가 막히면 그대로 두고 알린다.)
6. `pending` 에서 빼고, `.office/log.md` 에 `MM-DD HH:MM 대표 · [NNN] 결재, 원본에 합침`.
7. 끝: "원본에 들어갔어요. 다음 요청은 /office:ask 로."
