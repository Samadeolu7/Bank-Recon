#!/usr/bin/env bash
#
# Generates a new shared secret for the Django <-> Bank-Recon internal
# service call and writes it into both services' .env files in place.
#
# Bank-Recon is stateless and never calls out to Django — this token only
# authenticates Django's inbound POST to /api/internal/bank-feed/ingest-and-match.
# There's no rotation *protocol* here on purpose (see the design note in the
# repo history / conversation this came from): the real security boundary is
# that Bank-Recon's port is never published to the host or the internet, only
# reachable from Django's containers on the shared Docker network. This
# script just makes manual/periodic rotation a one-liner instead of an
# error-prone copy-paste between two files.
#
# Run this ON THE SERVER, from wherever both .env files live — pass their
# paths explicitly since Django and Bank-Recon are separate compose stacks.
#
# Usage:
#   ./rotate-token.sh /path/to/erp-backend/.env /path/to/bank-recon/.env [--show]
#
# After running, restart both services so they pick up the new value:
#   (cd /path/to/erp-backend && docker compose restart celery_worker)
#   (cd /path/to/bank-recon && docker compose restart bank-recon)
#
# --show prints the generated token (e.g. to copy into a secrets manager) —
# omitted by default so it doesn't end up in a terminal scrollback/screen
# recording/CI log by accident.

set -euo pipefail

DJANGO_ENV="${1:?Usage: rotate-token.sh <django .env path> <bank-recon .env path> [--show]}"
JAVA_ENV="${2:?Usage: rotate-token.sh <django .env path> <bank-recon .env path> [--show]}"
SHOW=false
[[ "${3:-}" == "--show" ]] && SHOW=true

for f in "$DJANGO_ENV" "$JAVA_ENV"; do
  [[ -f "$f" ]] || { echo "Not found: $f" >&2; exit 1; }
done

TOKEN=$(openssl rand -hex 32)

set_var() {
  local file="$1" key="$2"
  if grep -q "^${key}=" "$file"; then
    sed -i.bak "s|^${key}=.*|${key}=${TOKEN}|" "$file" && rm -f "${file}.bak"
  else
    echo "${key}=${TOKEN}" >> "$file"
  fi
}

set_var "$DJANGO_ENV" "INTERNAL_SERVICE_TOKEN"
set_var "$JAVA_ENV" "DJANGO_INTERNAL_SERVICE_TOKEN"

echo "Rotated. Restart both services to pick up the new token:"
echo "  (cd \"$(dirname "$DJANGO_ENV")\" && docker compose restart celery_worker)"
echo "  (cd \"$(dirname "$JAVA_ENV")\" && docker compose restart bank-recon)"

if $SHOW; then
  echo "New token: ${TOKEN}"
else
  echo "(token written to both files — re-run with --show to print it)"
fi
