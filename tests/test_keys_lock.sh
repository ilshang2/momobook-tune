#!/usr/bin/env bash
# 音量鍵翻頁：單例鎖、驅動重新綁定後不空轉、讀不到時退避
cd "$(dirname "$0")/.." || exit 1
. tests/lib_keys.sh

SH=sh; boot
# 單例鎖：第二份立刻結束，第一份還在
sh "$S" now & two=$!
wait_for '! kill -0 $two 2>/dev/null' || fail "第二份沒有結束"
kill -0 $pid 2>/dev/null || fail "第一份不該結束"
[ "$(wc -l < "$T/ge")" = 1 ] || fail "getevent 不該有兩份"

# 重新綁定：裝置節點換新，舊的 getevent 要被結束並重新接上
old=$(cat "$R/dev/.momotune-keys/getevent")
touch "$R/dev/input/new"; mv "$R/dev/input/new" "$R/dev/input/event3"
now() { cat "$R/dev/.momotune-keys/getevent" 2>/dev/null; }
wait_for 'n=$(now); [ -n "$n" ] && [ "$n" != "$old" ]' || fail "沒有重新接上裝置"
kill -0 "$old" 2>/dev/null && fail "舊的 getevent 還在"

# 結束時把 getevent 一起帶走
halt
wait_for '! kill -0 "$n" 2>/dev/null' || fail "結束後 getevent 還在"

# 上次異常結束留下的鎖（編號已經不是這個腳本）要能接手
mkdir "$R/dev/.momotune-keys"; echo 999999 > "$R/dev/.momotune-keys/pid"
boot; halt

# 一直讀不到（EOF）時要退避，不可以一直重試
touch "$T/eof"; : > "$T/slept"; boot
wait_for 'grep -q "^60$" "$T/slept"' || fail "沒有退避"
rm -f "$KL"; wait $pid; pid=
[ "$(grep -v '^1$\|^30$' "$T/slept" | head -6 | tr '\n' ' ')" = "2 4 8 16 32 60 " ] || fail "退避秒數不對：$(tr '\n' ' ' < "$T/slept")"
echo OK
