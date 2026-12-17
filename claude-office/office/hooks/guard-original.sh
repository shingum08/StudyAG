#!/usr/bin/env bash
# 클로드 오피스 — 원본 보호 훅 (안전 규칙 S1·S2)
# 원본(메인 작업 폴더)의 코드 파일을 Edit/Write 하려 하면 막는다.
# 허용: .office/ 아래 복사본(git worktree), .office/ 기록 파일, CLAUDE.md, .claude/, .gitignore
# 회사가 없는 프로젝트(.office/settings.json 없음)나 protect_original=false 면 아무것도 안 한다.
# 무엇이든 확실하지 않으면 막지 않는다(fail-open).

input="$(cat)"

# file_path 또는 notebook_path 뽑기 (jq 없이)
fp="$(printf '%s' "$input" | tr -d '\r' | grep -o '"\(file_path\|notebook_path\)"[[:space:]]*:[[:space:]]*"[^"]*"' | head -n1 | sed 's/^"[a-z_]*"[[:space:]]*:[[:space:]]*"//; s/"$//')"
[ -z "$fp" ] && exit 0
# JSON 이스케이프된 Windows 경로(C:\\Users\\..) → C:/Users/..
fp="$(printf '%s' "$fp" | sed 's#\\\\#/#g; s#\\#/#g')"

dir="$(dirname "$fp")"
# 아직 없는 폴더에 새 파일을 쓰는 경우: 있는 상위 폴더까지 올라간다
while [ ! -d "$dir" ] && [ "$dir" != "/" ] && [ "$dir" != "." ] && [ -n "$dir" ]; do
  parent="$(dirname "$dir")"; [ "$parent" = "$dir" ] && break; dir="$parent"
done
[ -d "$dir" ] || exit 0

top="$(git -C "$dir" rev-parse --show-toplevel 2>/dev/null)" || exit 0
gitdir="$(git -C "$dir" rev-parse --absolute-git-dir 2>/dev/null)" || exit 0
common="$(cd "$dir" && cd "$(git rev-parse --git-common-dir 2>/dev/null)" 2>/dev/null && pwd -P)" || exit 0
gitdir_real="$(cd "$gitdir" 2>/dev/null && pwd -P)" || exit 0

# 복사본(worktree) 안이면 허용
[ "$gitdir_real" != "$common" ] && exit 0

# 회사가 차려진 프로젝트인지
settings="$top/.office/settings.json"
[ -f "$settings" ] || exit 0
if tr -d ' \r\n\t' < "$settings" | grep -q '"protect_original":false'; then exit 0; fi

# 원본 안에서 허용되는 곳
case "$fp" in
  */.office/*|*/CLAUDE.md|*/.claude/*|*/.gitignore) exit 0 ;;
esac
# 상대 경로로 들어온 경우 대비
rel="${fp#"$top"/}"
case "$rel" in
  .office/*|CLAUDE.md|.claude/*|.gitignore) exit 0 ;;
esac

echo "[클로드 오피스] 원본 보호 중이라 이 파일은 고칠 수 없어요: $fp
직원은 .office/copies/<번호> 복사본에서만 일해요 (안전 규칙 S1·S2).
- 새 작업이면 /office:ask 로 요청하세요.
- 원본에 반영하려면 /office:approve 를 쓰세요.
- 보호를 잠시 끄려면 .office/settings.json 의 protect_original 을 false 로 바꾸세요." >&2
exit 2
