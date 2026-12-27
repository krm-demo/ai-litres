#!/usr/bin/env bash
# Puts the two secrets of the closed shelf into the SSM Parameter Store of AWS, encrypted. The owner runs it on their own
# computer; no value is shown or gets onto a command line.
#
#   scripts/bookshelf-secrets.sh [client_secret_….json]     # without a name: the newest such file in ~/Downloads
#
# The file is the one that Google offers with "Download JSON" when the sign-in client is created. The key that signs the
# cookies is made here at the first run and kept later; delete its parameter and run this again to end all sessions.
# Uses the current AWS CLI profile (AWS_PROFILE). Needs: aws, openssl.
set -euo pipefail

SITE=https://bookshelf.krm-demo.org
NAME=/ai-litres/bookshelf
export AWS_REGION=us-east-1
die() { echo "$*" >&2; exit 1; }

FILE="${1:-$(ls -t "$HOME"/Downloads/client_secret_*.json 2>/dev/null | head -1 || true)}"
[ -s "$FILE" ] || die "no file client_secret_….json in ~/Downloads: create the sign-in client at Google and press Download JSON"
grep -q '"client_secret"' "$FILE" || die "$FILE has no client secret: Google gives it only when the client is created"
grep -q '"web"' "$FILE" || die "$FILE is not for a web application"
grep -q "\"$SITE/callback\"" "$FILE" || die "$FILE does not have the redirect address $SITE/callback"
aws sts get-caller-identity >/dev/null || die "the AWS CLI is not signed in"

aws ssm put-parameter --name "$NAME/google-client" --type SecureString --overwrite --value "file://$FILE" >/dev/null
echo "saved: $NAME/google-client"
if aws ssm describe-parameters --parameter-filters "Key=Name,Values=$NAME/cookie-key" --query 'Parameters[].Name' --output text |
  grep -q cookie-key; then
  echo "kept:  $NAME/cookie-key"
else
  KEY_FILE=$(mktemp)
  trap 'rm -f "$KEY_FILE"' EXIT
  openssl rand -hex 32 | tr -d '\n' >"$KEY_FILE"
  aws ssm put-parameter --name "$NAME/cookie-key" --type SecureString --value "file://$KEY_FILE" >/dev/null
  echo "saved: $NAME/cookie-key"
fi
echo "Done. You can delete $FILE now."
