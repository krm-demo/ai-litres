#!/usr/bin/env bash
# Puts a built jar and the template into a running stack: the public site, or the closed shelf. The owner's key and all
# settings stay as they are. GitHub Actions runs it after every merge into main (.github/workflows/build.yml).
#
#   scripts/deploy-main.sh target/ai-litres.jar                       # ai-litres, infra/library-api.yaml
#   scripts/deploy-main.sh target/ai-litres.jar ai-litres-bookshelf   # infra/bookshelf.yaml
#
# It skips a commit that changes neither the program nor the template. For the site CloudFormation works with the role
# ai-litres-cloudformation (infra/github-deploy.yaml), for the shelf with the rights of the caller (infra/bookshelf.yaml).
# What those do not allow fails, and CloudFormation takes the update back; such a change is made by the owner.
# Needs: aws, git with the full history, curl.
set -euo pipefail

export AWS_REGION=us-east-1
JAR="${1:?usage: scripts/deploy-main.sh <jar> [<stack>]}"
STACK="${2:-ai-litres}"
case "$STACK" in
  ai-litres) TEMPLATE=library-api.yaml CHECK='api/v1/books?limit=1' ;;
  ai-litres-bookshelf) TEMPLATE=bookshelf.yaml CHECK=login ;;   # a redirect to Google: the secrets are readable too
  *) echo "unknown stack $STACK" >&2; exit 2 ;;
esac
TEMPLATE="$(dirname "$0")/../infra/$TEMPLATE"
sha256() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi | cut -d' ' -f1; }  # Linux / macOS
stack() { aws cloudformation describe-stacks --stack-name "$STACK" --query "Stacks[0].$1" --output text; }

LIVE=$(stack "Parameters[?ParameterKey=='CodeKey'].ParameterValue")   # lambda/<stack>-<commit>-<hash>.jar
COMMIT=$(sed -E 's|^lambda/.*-([0-9a-f]+)-[0-9a-f]+\.jar$|\1|' <<<"$LIVE")
SAME_CODE=
if git cat-file -e "$COMMIT^{commit}" 2>/dev/null && git diff --quiet "$COMMIT" HEAD -- src pom.xml; then SAME_CODE=yes; fi
LIVE_TEMPLATE=$(aws cloudformation get-template --stack-name "$STACK" --query TemplateBody --output text)
if [ "$SAME_CODE" ] && [ "$LIVE_TEMPLATE" = "$(cat "$TEMPLATE")" ]; then
  echo "the program and the template are the same as in $COMMIT, which is live: nothing to deploy"
  exit 0
fi

ACCOUNT=$(aws sts get-caller-identity --query Account --output text)
KEY="$LIVE"
if [ -z "$SAME_CODE" ]; then
  BUCKET=$(stack "Parameters[?ParameterKey=='CodeBucket'].ParameterValue")
  KEY="lambda/$STACK-$(git rev-parse --short HEAD)-$(sha256 <"$JAR" | cut -c1-12).jar"
  aws s3 cp --only-show-errors "$JAR" "s3://$BUCKET/$KEY"
fi
echo "== $LIVE -> $KEY"
# Settings that are not named here keep their last value. Not "aws cloudformation deploy": it needs one more right.
PARAMETERS=("ParameterKey=CodeKey,ParameterValue=$KEY")
ROLE=()
if [ "$STACK" = ai-litres ]; then
  ROLE=(--role-arn "arn:aws:iam::$ACCOUNT:role/ai-litres-cloudformation")
  PARAMETERS+=("ParameterKey=LambdaLimit,ParameterValue=arn:aws:iam::$ACCOUNT:policy/ai-litres-lambda-limit")
fi
for NAME in $(stack 'Parameters[].ParameterKey'); do
  case "$NAME" in CodeKey | LambdaLimit) continue ;; esac
  if grep -q "^  $NAME:\$" "$TEMPLATE"; then PARAMETERS+=("ParameterKey=$NAME,UsePreviousValue=true"); fi
done
CHANGES="github-$(git rev-parse --short HEAD)-$(date +%s)"
aws cloudformation create-change-set --stack-name "$STACK" --change-set-name "$CHANGES" --change-set-type UPDATE \
  --template-body "file://$TEMPLATE" --capabilities CAPABILITY_NAMED_IAM --parameters "${PARAMETERS[@]}" ${ROLE[@]+"${ROLE[@]}"} >/dev/null
changes() { aws cloudformation describe-change-set --stack-name "$STACK" --change-set-name "$CHANGES" --query "$1" --output text; }
aws cloudformation wait change-set-create-complete --stack-name "$STACK" --change-set-name "$CHANGES" || {
  changes StatusReason >&2
  exit 1
}
changes 'Changes[].ResourceChange.[Action, LogicalResourceId, Replacement]'
aws cloudformation execute-change-set --stack-name "$STACK" --change-set-name "$CHANGES"
aws cloudformation wait stack-update-complete --stack-name "$STACK" || {
  aws cloudformation describe-stack-events --stack-name "$STACK" --max-items 60 --output text \
    --query "StackEvents[?contains(ResourceStatus, 'FAILED')].[LogicalResourceId, ResourceStatusReason]" >&2
  exit 1
}
URL=$(stack "Outputs[?OutputKey=='Url'].OutputValue")
curl -sS --fail --retry 5 --retry-all-errors -o /dev/null "${URL%/}/$CHECK"
echo "live: $URL"
