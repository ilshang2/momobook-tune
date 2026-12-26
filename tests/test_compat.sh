#!/bin/sh
# compat.json 格式正確，且 docs/COMPAT.md 是由它產生的（兩者一致）
cd "$(dirname "$0")/.." || exit 1
PY=$(command -v python3 || command -v python) || { echo "找不到 python"; exit 1; }
"$PY" -I tools/compat_md.py --check || exit 1
