#!/bin/bash
# ha/ha-report.sh：重畫不誤關、待機圖
cd "$(dirname "$0")/.." || exit 1
. tests/ha_fake.sh

init; drain() { est=''; days=null; }; reading
title=牧場; ha=1; hatime=08:00; st=未充電; cap=80; clock
# ── 重畫 ──
try() { WAKE=$1; AFTER=$2; WAKE_AGO=$3; IDLE_AGO=$4; : > $W/input.log; redraw; tr '\n' ' ' < $W/input.log; }
is "螢幕關著：開再關" "$(try Asleep Awake 2300 2290)" "KEYCODE_WAKEUP KEYCODE_SLEEP "
is "螢幕本來就開著：不碰" "$(try Awake Awake 2300 2290)" ""
is "期間使用者操作：不關" "$(try Asleep Awake 2300 400)" "KEYCODE_WAKEUP "
is "期間使用者自己關掉：不再送" "$(try Asleep Asleep 2300 400)" "KEYCODE_WAKEUP "

# ── 等新圖、內容沒變不重畫 ──
echo 0 > $D/dash; lastkey=""; PNG=1; publish
is "新圖複製過去" "$(cat $W/mogu/dash.png)/$fresh" 圖1/1
: > $W/am.log; publish; is "內容沒變不送" "$(cat $W/am.log)/$fresh" /0
now=$((now + 3700)); PNG=2; publish; is "超過一小時更新一次" "$(cat $W/mogu/dash.png)/$fresh" 圖2/1
lastkey=""; PNG=0; publish; is "App 沒畫新圖：逾時，不重畫" "$fresh" 0
# 立架模式
echo 30 > $D/dash; echo Charging > $W/batt/status; WAKE=Asleep; AFTER=Awake; WAKE_AGO=2300; IDLE_AGO=2290
echo 1 > $TICK; PNG=3; lastkey=""; : > $W/input.log; step
is "立架：接電源且圖有變才重畫" "$(tr '\n' ' ' < $W/input.log)" "KEYCODE_WAKEUP KEYCODE_SLEEP "
WAKE=Asleep; echo 2 > $TICK; : > $W/input.log; step; is "立架：內容沒變不閃" "$(cat $W/input.log)" ""

finish "ha-report 重畫不誤關、待機圖"
