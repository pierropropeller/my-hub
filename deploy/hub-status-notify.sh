#!/data/data/com.termux/files/usr/bin/sh
# Persistent status notification (green/red) — the answer to spike question 1:
# "process 死咗嘅時候，我點知？" Polls the local /healthz endpoint on an
# interval and updates a single ongoing notification in place, so it's
# visible without opening Termux or waiting for Claude to time out.
#
# Requires: termux-api package + Termux:API app installed, notification
# permission granted.

ENV_FILE="$HOME/.molly-hub.env"
if [ -f "$ENV_FILE" ]; then
  set -a
  . "$ENV_FILE"
  set +a
fi

PORT="${PORT:-8787}"
INTERVAL="${HUB_STATUS_INTERVAL_SECONDS:-30}"
NOTIF_ID="molly_hub_status"

while true; do
  NOW="$(date '+%Y-%m-%d %H:%M:%S')"

  if [ -z "$HUB_TOKEN" ]; then
    termux-notification \
      --id "$NOTIF_ID" \
      --title "Molly Hub: config error" \
      --content "HUB_TOKEN not set in $ENV_FILE" \
      --priority high --ongoing --alert-once
  else
    HTTP_CODE="$(curl -s -o /dev/null -m 5 -w '%{http_code}' \
      -H "Authorization: Bearer $HUB_TOKEN" \
      "http://127.0.0.1:${PORT}/healthz")"

    if [ "$HTTP_CODE" = "200" ]; then
      termux-notification \
        --id "$NOTIF_ID" \
        --title "Molly Hub: alive" \
        --content "green — last check ${NOW}" \
        --led-color 00FF00 \
        --priority low --ongoing --alert-once
    else
      termux-notification \
        --id "$NOTIF_ID" \
        --title "Molly Hub: DOWN" \
        --content "red — last check ${NOW} (http ${HTTP_CODE:-timeout})" \
        --led-color FF0000 \
        --priority high --ongoing
    fi
  fi

  sleep "$INTERVAL"
done
