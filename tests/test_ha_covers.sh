#!/bin/bash
# ha/ha-report.sh：書封、單例鎖
cd "$(dirname "$0")/.." || exit 1
. tests/ha_fake.sh
init

# ── 書封 ──
own=1:1; H=$W/data/com.hyread.reader.v3; E=$H/files/1_EPUB; mkdir -p $H/shared_prefs $E/HYWEB/Cover $E/OEBPS
echo 封面A > $E/HYWEB/Cover/sleepCover.jpg; echo '<dc:title id="t">甲 &amp; 乙</dc:title>' > $E/OEBPS/content.opf
echo "<string name=\"LastReadCover\">$E/HYWEB/Cover/sleepCover.jpg</string>" > $H/shared_prefs/HIBERNATE_PIC.xml
touch -t 202612010830.00 $H/shared_prefs/HIBERNATE_PIC.xml
covers
is "HyRead 封面" "$(cat $W/app/cover_hyread.jpg)/$(cat $W/app/cover.jpg)" 封面A/封面A
is "HyRead 時間" "$(date -r $W/app/cover_hyread.jpg +%m%d%H%M)" 12010830
is "HyRead 書名" "$(cat $W/app/cover_hyread.txt)" "甲 & 乙"
if command -v unzip >/dev/null && command -v python >/dev/null; then
  unzip1() { command unzip -p "$1" "$2" 2>/dev/null; }
  python - "$W/sd/書 一.epub" <<'P'
import sys, zipfile
z = zipfile.ZipFile(sys.argv[1], 'w')
z.writestr('META-INF/container.xml', '<container><rootfiles>\n<rootfile media-type="x" full-path="OEBPS/content.opf"/></rootfiles></container>')
z.writestr('OEBPS/content.opf', '<package><metadata><meta name="cover"\n content="c1"/></metadata><manifest><item id="x" href="a.xhtml"/><item href="img/my%20pic.jpg" id="c1" media-type="image/jpeg"/></manifest></package>')
z.writestr('OEBPS/img/my pic.jpg', 'JPGDATA')
P
  mkdir -p "$W/sd/書 一.sdr"
  printf 'return {\n    [1] = {\n        ["time"] = 1798176448,\n        ["file"] = "/storage/emulated/0/書 一.epub",\n    },\n    [2] = {\n        ["file"] = "/x.epub",\n    },\n}\n' > $W/sd/koreader/history.lua
  printf 'return {\n    ["doc_props"] = {\n        ["title"] = "書\\"一\\"",\n    },\n}\n' > "$W/sd/書 一.sdr/metadata.epub.lua"
  touch -t 202612020900.00 $W/sd/koreader/history.lua; touch -t 202612021000.00 "$W/sd/書 一.sdr/metadata.epub.lua"
  covers
  is "KOReader 封面" "$(cat $W/app/cover_koreader.jpg)" JPGDATA
  is "KOReader 書名" "$(cat $W/app/cover_koreader.txt)" '書"一"'
  is "KOReader 時間取進度檔" "$(date -r $W/app/cover_koreader.jpg +%m%d%H%M)" 12021000
fi
M1=$W/data/com.moan.momoeinkreader/databases; mkdir -p $M1; echo db > $M1/m_database; echo wal > $M1/m_database-wal; echo room > $M1/mybook-room.db
echo 封面M > $W/momo.jpg; : > $D/lastread.dex
lastread() { echo "$*" >> $W/lr.log; printf '1798176448\t書名\t%s\n' "$W/momo.jpg"; }
covers
is "momo 資料庫複本" "$(cat $W/app/momo2.db $W/app/momo2.db-wal $W/app/momo.db | tr '\n' ' ')" "db wal room "
is "momo 封面" "$(cat $W/app/cover_momo.jpg)/$(cat $W/app/cover_momo.txt)/$(stat -c %Y $W/app/cover_momo.jpg)" 封面M/書名/1798176448
covers; is "資料庫沒變不重查" "$(wc -l < $W/lr.log | tr -d ' ')" 1

# ── 單例鎖 ──
lock; is "拿到鎖" "$?/$(cat $D/lock/pid)" "0/$$"
running() { return 0; }; echo 999999 > $D/lock/pid; lock; is "已有一份在跑" $? 1
running() { return 1; }; lock; is "舊鎖接手" "$?/$(cat $D/lock/pid)" "0/$$"

finish "ha-report 書封、單例鎖"
