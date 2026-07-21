#!/data/data/com.termux/files/usr/bin/sh
# Install this under ~/.termux/boot/ (Termux:Boot runs everything there on
# device boot). It brings the termux-services supervisor up if it isn't
# already running, then enables + starts the three molly-hub services.
#
# This script existing and firing is exactly what spike question 2 ("熄屏 /
# Doze / 重開機之後，隔幾耐仲通？") is measuring — treat any delay or failure
# here as data, not just a bug to silently work around.

termux-wake-lock

SV_DIR="$PREFIX/var/service"

if ! pgrep -f "runsvdir $SV_DIR" >/dev/null 2>&1; then
  runsvdir "$SV_DIR" > "$HOME/.runsvdir.log" 2>&1 &
  sleep 2
fi

for svc in molly-hub cloudflared-tunnel hub-status-notify; do
  sv-enable "$svc" >/dev/null 2>&1
  sv up "$svc" >/dev/null 2>&1
done
