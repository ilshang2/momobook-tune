#!/bin/bash
# ha/ha-report.sh：休眠缺口、跨午夜、閱讀統計、到期、間隔
cd "$(dirname "$0")/.." || exit 1
. tests/ha_fake.sh

# ── 跨午夜 ──
init
M=$(date -d "2026-12-26 00:00:00" +%s)
credit $((M + 20)) 60 0
is "跨午夜：昨天" "$(today 2026-12-25)" 40
is "跨午夜：今天" "$(today 2026-12-26)" 20
credit $((M + 8 * 3600 + 9 * 60 + 8)) 60 0           # 08:09:08：開頭 0 不能被當成八進位
is "一般時段" "$(today 2026-12-26)" 80
credit $((M + 20)) 60 330                              # 最後操作在 330 秒前：只算前 30 秒，全部在昨天
is "閒置只算到操作後 5 分鐘" "$(today 2026-12-25)" 70
is "閒置那段不算到今天" "$(today 2026-12-26)" 80
credit $((M + 500)) 60 9999
is "閒置太久不算" "$(today 2026-12-26)" 80

# ── 休眠缺口 ──
rm -f $D/read/*; init; now=$((M + 36000)); d=2026-12-26
sample; pass 10; beat 25; pass 10; beat 25
is "清醒時間累積" $pend 20
now=$((now + 20)); lastwall=$now
pass 14400; beat 25                                    # 休眠 4 小時
is "偵測到休眠" $slept 1
is "休眠不算進清醒時間" $pend 20
now=$((now + 14400)); sample
is "醒來只記睡前那 20 秒" "$(today $d)" 20
pass 10; beat 25; now=$((now + 10)); sample
is "醒來之後照常計算" "$(today $d)" 30
FG=com.android.settings; pass 10; beat 25; now=$((now + 10)); sample
is "不是閱讀 App 不算" "$(today $d)" 30
is "離開閱讀 App 會觸發本機更新" $lastlocal 0
FG=org.koreader.launcher; WAKE=Asleep; pass 10; beat 25; sample
is "螢幕關著不算" "$(today $d)" 30
WAKE=Awake
IDLE_AGO=3000000000; power; secs "$idle_ms"; is "超過 32 位元的毫秒" $REPLY 999999
IDLE_AGO=1000

# ── 閱讀統計 ──
rm -f $D/read/*
date() { case "$*" in +%Y-%m-%d) echo 2026-03-02 ;; *) command date "$@" ;; esac; }
echo 600 > $D/read/2026-03-01; echo 300 > $D/read/2026-02-28; echo 299 > $D/read/2026-02-27; echo 1200 > $D/read/2026-02-20; echo 60 > $D/read/2025-12-31
reading
is "近 7 天" "$r7" 0,0,0,4,5,10,0
is "本週合計" $sum7 19
is "上週合計" $prev7 20
is "近 30 天合計" $sum30 39
is "今天還沒讀，連續天數不中斷" $streak 2
is "30 天筆數" "$(echo "$r30" | tr ',' '\n' | wc -l | tr -d ' ')" 30
echo 125 > $D/read/2026-03-02; reading; is "今日分鐘" $today_min 2

# ── 借書到期 ──
echo '[{"title":"說\"due\":\"2026-03-02\"","library":"國資圖","due":"2026-03-05"},{"title":"b","library":"","due":"2026-03-03"},{"title":"c","library":"","due":"2026-02-27"}]' > $W/app/due.json
due; is "最近到期天數" "$days_due" 1; is "過期本數" "$overdue" 1
echo '[]' > $W/app/due.json; due; is "空清單" "$days_due" unknown
echo '壞掉' > $W/app/due.json; due; is "壞檔" "$days_due/$due_items" 'unknown/[]'
unset -f date

# ── 間隔 ──
rm -f $D/interval
st=充電中; hour=2; interval; is "插電" $every 300
st=未充電; hour=12; interval; is "電池白天" $every 900
hour=23; interval; is "電池 23 點" $every 1800
hour=5; interval; is "電池 5 點" $every 1800
hour=6; interval; is "電池 6 點" $every 900
printf '3 20 60\r\n' > $D/interval; interval; is "設定檔（CRLF）" $every 1200
echo 10 > $D/interval; hour=0; interval; is "只寫一個數字" $every 600
echo '0 abc 99999' > $D/interval; interval; is "亂寫用預設" $every 1800
INTERVAL=120; interval; is "INTERVAL 環境變數優先" $every 120; INTERVAL=""
every=300; r=""; for fails in 1 2 3 4 5; do backoff; r="$r $hold"; done
is "退避" "$r" " 60 600 1200 1800 1800"
every=3600; fails=5; backoff; is "退避不比原本間隔短" $hold 3600
rm -f $D/interval

finish "ha-report 休眠缺口、跨午夜、閱讀統計、到期、間隔"
