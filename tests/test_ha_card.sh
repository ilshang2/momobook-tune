#!/bin/bash
# ha/ha-report.sh：感測器狀態、斷線保留、沒設定 HA
cd "$(dirname "$0")/.." || exit 1
. tests/ha_fake.sh
init

# ── 感測器狀態與警示 ──
printf 'title=牧場\r\nCO₂|sensor.co2|0|>2500\r\n溫度|sensor.t|1|>30\nVPN|binary_sensor.vpn|on=連線;off=斷線|=off\n濕度|sensor.h|0|<10' > $D/card
res() { printf '%s\t%s\t=%s\t=%s\n' "$@" >> $T/res; }
msgent=input_text.momobook_message; alarm=""
: > $T/res; res sensor.co2 200 2800.4 ppm; res sensor.t 200 25.26 °C; res binary_sensor.vpn 200 on ""; res sensor.h 200 "" %; res $msgent 200 "記得|換水" ""
compose
is "標題去掉 CR" "$title" 牧場
is "正常與警示" "$body" "!CO₂ 2800 ppm　　溫度 25.3°C|VPN 連線　　?濕度 —"
is "警示項目" "$alarm" "|CO₂|"
is "留言" "$message" "記得|換水"
: > $T/res; res sensor.co2 200 unavailable ppm; res sensor.t 200 unknown °C; res binary_sensor.vpn 404 "" ""; res sensor.h 200 5 %; res $msgent 404 "" ""
compose
is "四種離線都不判斷，警示中的維持警示" "$body" "!?CO₂ —　　?溫度 —|?VPN —　　!濕度 5%"
is "警示保留並加入新的" "$alarm" "|CO₂|濕度|"
is "沒有留言實體" "$message" ""
: > $T/res; res sensor.co2 200 900 ppm; res sensor.t 200 壞掉 °C; res binary_sensor.vpn 200 off ""; res sensor.h 200 50 %
compose; is "恢復正常才解除" "$alarm" "|VPN|"
has "非數字原樣顯示、不判斷" "$body" "　　溫度 壞掉°C"

# ── HA 斷線 ──
for f in url token pin hapost.dex; do echo x > $D/$f; done
RC=0
hapost() { [ $RC = 0 ] && printf 'sensor.co2\t200\t=2800\t=ppm\n'; cp $T/req $W/req.last; return $RC; }
rm -f $W/app/due.json; echo '[{"title":"書","library":"","due":"2099-01-01"}]' > $W/app/due.json
init; clock; WAKE=Asleep; AFTER=Awake; : > $W/am.log
step
has "正常時帶標題" "$(cat $W/am.log)" "--ez stale false --es title 牧場"
is "有警示" "$alarm" "|CO₂|"
has "批次裡有借書到期" "$(cat $W/req.last)" "sensor.momobook_due"
is "同一實體只讀一次" "$(grep -c 'G.sensor.co2' $W/req.last)" 1
is "批次檔用完就刪" "$([ -f $T/req ] && echo 還在)" ""
RC=3; nextha=0; lastkey=""; : > $W/am.log; step
has "斷線送 stale" "$(cat $W/am.log)" "--ez stale true"
hasnt "斷線不帶 body" "$(cat $W/am.log)" "--es body"
is "斷線保留警示" "$alarm" "|CO₂|"
is "第一次失敗 1 分鐘後再試" $((nextha - now)) 60
: > $W/am.log; nextha=0; step
is "斷線狀態沒變不重送" "$(cat $W/am.log)" ""
echo 1 > $D/readonly; requests; hasnt "readonly 不寫入" "$(cat $T/req)" "P	"; has "readonly 仍讀取" "$(cat $T/req)" "G	sensor.co2"; rm -f $D/readonly
echo id > $D/webhook; requests; hasnt "webhook 不用 POST states" "$(cat $T/req)" "P	"; is "webhook 併成一包" "$(grep -c '^W	{"sensor.momobook_battery":{' $T/req)" 1; rm -f $D/webhook
# 剛醒來先等 Wi-Fi
nextha=0; resumed=$upnow; RC=0; stale=1; step; is "醒來 20 秒內不連線" $stale 1
pass 21; beat 25; step; is "之後才連線" $stale 0

# ── 沒設定 HA ──
rm -f $D/url; lastkey=""; : > $W/am.log; nextha=0; pkg=""; : > $W/req.last; step
has "沒設定 HA 照樣更新" "$(cat $W/am.log)" "--es r30"
hasnt "沒設定 HA 不算斷線" "$(cat $W/am.log)" "stale true"
is "沒設定 HA 不連線" "$(cat $W/req.last)" ""
is "沒設定 HA 也照間隔" $((nextha - now)) $every

# ── 省工：一輪 dumpsys power 只跑一次 ──
nextha=0; WAKE=Awake; pend=60; rm -f $D/dash; : > $W/dumpsys.log; step
is "一輪一次 dumpsys power" "$(grep -c power $W/dumpsys.log)" 1

finish "ha-report 感測器狀態、斷線保留、沒設定 HA"
