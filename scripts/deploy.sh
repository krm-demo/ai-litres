#!/usr/bin/env bash
# Builds the jar and deploys (or updates) the ai-litres stack in us-east-1.
#
#   scripts/deploy.sh
#   DOMAIN=books.krm-demo.org HOSTED_ZONE_ID=<id of the krm-demo.org zone> scripts/deploy.sh   # through CloudFront
#
# The first run makes the owner's key and keeps it in ~/.config/ai-litres/key (only you can read the file); AWS gets
# only its SHA-256. Delete the file and deploy again to change the key.
# Settings that are not given again keep their last value in the stack: DOMAIN, HOSTED_ZONE_ID, MAX_CONCURRENCY,
# REQUESTS_PER_IP (in 5 minutes; the search asks several times while somebody types a word).
# Uses the current AWS CLI profile (AWS_PROFILE). Needs: java 21, mvn, aws, openssl.
set -euo pipefail

REGION=us-east-1
STACK=ai-litres
KEY_FILE="${AI_LITRES_KEY_FILE:-$HOME/.config/ai-litres/key}"
cd "$(dirname "$0")/.."

sha256() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi | cut -d' ' -f1; }  # Linux / macOS

ACCOUNT=$(aws sts get-caller-identity --query Account --output text)
BUCKET="ai-litres-artifacts-$ACCOUNT"

if [ ! -s "$KEY_FILE" ]; then
  mkdir -p "$(dirname "$KEY_FILE")"
  (umask 077; openssl rand -hex 32 >"$KEY_FILE")
  echo "== new owner key in $KEY_FILE"
fi
OWNER_KEY_SHA256=$(tr -d '\r\n' <"$KEY_FILE" | sha256)

echo "== build"
mvn -B -q package
JAR=target/ai-litres.jar
KEY="lambda/ai-litres-$(git rev-parse --short HEAD)-$(sha256 <"$JAR" | cut -c1-12).jar"

echo "== upload s3://$BUCKET/$KEY"
if ! aws s3api head-bucket --bucket "$BUCKET" 2>/dev/null; then
  aws s3api create-bucket --bucket "$BUCKET" --region "$REGION"
  aws s3api put-public-access-block --bucket "$BUCKET" --public-access-block-configuration \
    BlockPublicAcls=true,IgnorePublicAcls=true,BlockPublicPolicy=true,RestrictPublicBuckets=true
fi
aws s3 cp "$JAR" "s3://$BUCKET/$KEY" --region "$REGION"

echo "== deploy stack $STACK"
aws cloudformation deploy --region "$REGION" --stack-name "$STACK" --no-fail-on-empty-changeset \
  --template-file infra/library-api.yaml --capabilities CAPABILITY_IAM \
  --parameter-overrides CodeBucket="$BUCKET" CodeKey="$KEY" OwnerKeySha256="$OWNER_KEY_SHA256" \
  ${REQUESTS_PER_IP:+RequestsPerIp="$REQUESTS_PER_IP"} \
  ${MAX_CONCURRENCY:+MaxConcurrency="$MAX_CONCURRENCY"} \
  ${DOMAIN:+DomainName="$DOMAIN"} ${HOSTED_ZONE_ID:+HostedZoneId="$HOSTED_ZONE_ID"}

aws cloudformation describe-stacks --region "$REGION" --stack-name "$STACK" \
  --query 'Stacks[0].Outputs[].[OutputKey,OutputValue]' --output table
