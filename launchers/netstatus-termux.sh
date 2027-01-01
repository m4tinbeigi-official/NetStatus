#!/data/data/com.termux/files/usr/bin/bash
# Android / Termux: no GUI, CLI report
cd "$(dirname "$0")/.."
python3 netstatus.py "$@"
