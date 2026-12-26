#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# 執行全部電腦端測試（不需要閱讀器）：tests/test_*.sh 與 tests/java/*Test.java。
# 用法：bash tests/run.sh [名稱片段]     例：bash tests/run.sh transfer
# 環境變數：JAVA_HOME（JDK 17 以上，沒設就用 PATH 裡的 javac）、JOBS（並行數，最多 4）、TEST_TIMEOUT（每支超過幾秒就中止，預設 300）
# 較重的 shell 測試在 Windows 或忙碌的電腦上可能要一兩分鐘；還是不夠就設 TEST_TIMEOUT=600
# 可在 Windows Git Bash 與 Linux 執行。
set -u
# 整份包在 main 裡：bash 是邊讀邊執行，執行途中檔案被改到會跑錯行；包起來就會先讀完才開始
main() {
unset MSYS_NO_PATHCONV MSYS2_ARG_CONV_EXCL   # 有些人為了 adb 設過，會讓 javac 收到 /tmp/... 這種 Windows 看不懂的路徑

HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
REPO=$(dirname "$HERE")
MAIN=$REPO/android/app/src/main/java
TEST_TIMEOUT=${TEST_TIMEOUT:-300}   # 防止卡死用；每支測試的目標仍是 60 秒內，但電腦忙的時候 Git Bash 會慢好幾倍

limited() { if timeout --version >/dev/null 2>&1; then timeout "$TEST_TIMEOUT" "$@"; else "$@"; fi; }

java_tool() {  # java_tool javac → 印出執行檔路徑
  if [ -n "${JAVA_HOME:-}" ]; then
    local h=$JAVA_HOME x
    command -v cygpath >/dev/null 2>&1 && h=$(cygpath -u "$h")
    for x in "$h/bin/$1" "$h/bin/$1.exe"; do [ -f "$x" ] && { echo "$x"; return 0; }; done
    echo "JAVA_HOME 裡找不到 $1：$JAVA_HOME" >&2; return 1
  fi
  command -v "$1" || { echo "找不到 $1：請設定 JAVA_HOME（JDK 17 以上）" >&2; return 1; }
}

# // SRC: 後面的路徑依序找：repo 根目錄、android/app/src/main/java、同層套件資料夾、測試檔旁邊
find_src() {
  local d
  for d in "$REPO" "$MAIN" "$MAIN/tw/momotune" "$HERE/java"; do
    [ -f "$d/$1" ] && { echo "$d/$1"; return 0; }
  done
  echo "SRC 找不到：$1" >&2; return 1
}

run_java() {
  local f=$1 out=$2 javac java s p pkg cls srcs=()
  javac=$(java_tool javac) && java=$(java_tool java) || return 1
  for s in $(tr -d '\r' < "$f" | sed -n 's:^[[:space:]]*//[[:space:]]*SRC\:::p'); do
    p=$(find_src "$s") || return 1
    srcs+=("$p")
  done
  mkdir -p "$out"
  "$javac" -J-Dfile.encoding=UTF-8 -encoding UTF-8 -nowarn -d "$out" "$f" ${srcs[@]+"${srcs[@]}"} || return 1
  pkg=$(tr -d '\r' < "$f" | sed -n 's/^[[:space:]]*package[[:space:]][[:space:]]*\([A-Za-z0-9_.]*\)[[:space:]]*;.*/\1/p' | head -1)
  cls=$(basename "$f" .java)
  limited "$java" -ea -Dfile.encoding=UTF-8 -Dsun.stdout.encoding=UTF-8 -Dsun.stderr.encoding=UTF-8 \
    -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "$out" "${pkg:+$pkg.}$cls"
}

# 內部用：跑單獨一支，結果寫進 $RUN_TMP
if [ "${1:-}" = --one ]; then
  f=$2; name=$(basename "$f"); log=$RUN_TMP/$name.log; t0=$(date +%s)
  cd "$REPO" || exit 1
  case "$f" in
    *.java) run_java "$f" "$RUN_TMP/$name.classes" >"$log" 2>&1 </dev/null ;;
    *) limited bash "$f" >"$log" 2>&1 </dev/null ;;
  esac
  rc=$?; sec=$(( $(date +%s) - t0 ))
  if [ $rc -eq 0 ]; then
    slow=""; [ $sec -gt 60 ] && slow="，超過 60 秒的目標"
    echo "通過  $name（${sec} 秒$slow）"; : > "$RUN_TMP/$name.ok"
  else
    [ $rc -eq 124 ] && echo "超過 $TEST_TIMEOUT 秒" >> "$log"
    { echo "失敗  $name（結束碼 $rc，${sec} 秒）"; sed 's/^/      /' "$log" | tail -60; }
  fi
  exit 0
fi

JOBS=${JOBS:-4}
case "$JOBS" in ''|*[!0-9]*|0) JOBS=4 ;; esac
[ "$JOBS" -gt 4 ] && JOBS=4
want=${1:-}

list=()
for f in "$HERE"/test_*.sh "$HERE"/java/*Test.java; do
  [ -f "$f" ] || continue
  case "$(basename "$f")" in *"$want"*) list+=("$f") ;; esac
done
[ ${#list[@]} -gt 0 ] || { echo "沒有找到測試${want:+（$want）}" >&2; exit 1; }

RUN_TMP=$(mktemp -d) || exit 1
export RUN_TMP TEST_TIMEOUT
trap 'rm -rf "$RUN_TMP"' EXIT

printf '%s\0' "${list[@]}" | xargs -0 -n 1 -P "$JOBS" bash "$HERE/run.sh" --one
xrc=$?   # 每支的成敗看 .ok 檔（沒跑到就沒有檔案，算失敗）；這裡只抓 xargs 或 run.sh 本身出錯

pass=0; failed=()
for f in "${list[@]}"; do
  n=$(basename "$f")
  if [ -f "$RUN_TMP/$n.ok" ]; then pass=$((pass + 1)); else failed+=("$n"); fi
done
echo "────"
echo "共 ${#list[@]} 支：通過 $pass、失敗 ${#failed[@]}"
if [ ${#failed[@]} -gt 0 ]; then printf '  失敗：%s\n' "${failed[@]}"; exit 1; fi
if [ $xrc -ne 0 ]; then echo "測試程式本身出錯（結束碼 $xrc），這次結果不算數" >&2; exit 1; fi
exit 0
}
main "$@"
