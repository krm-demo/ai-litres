#!/usr/bin/env bash
# Puts a built jar into the running stack ai-litres and changes nothing else: the template, the owner's key and all
# settings stay as they are. GitHub Actions runs it after every merge into main (.github/workflows/build.yml).
#
#   scripts/deploy-code.sh target/ai-litres.jar
#
# It skips a commit that changes nothing in the program, and stops when infra/library-api.yaml differs from the live
# template: such a release goes through scripts/deploy.sh. Needs: aws, git with the full history, curl.
set -euo pipefail

export AWS_REGION=us-east-1
STACK=ai-litres
JAR="${1:?usage: scripts/deploy-code.sh <jar>}"
TEMPLATE="$(dirname "$0")/../infra/library-api.yaml"
sha256() { if command -v sha256sum >/dev/null; then sha256sum; else shasum -a 256; fi | cut -d' ' -f1; }  # Linux / macOS
stack() { aws cloudformation describe-stacks --stack-name "$STACK" --query "Stacks[0].$1" --output text; }

if [ "$(aws cloudformation get-template --stack-name "$STACK" --query TemplateBody --output text)" != "$(cat "$TEMPLATE")" ]; then
  echo "infra/library-api.yaml differs from the live stack: deploy this release with scripts/deploy.sh" >&2
  exit 1
fi

LIVE=$(stack "Parameters[?ParameterKey=='CodeKey'].ParameterValue")   # lambda/ai-litres-<commit>-<hash>.jar
COMMIT=$(sed -E 's|^lambda/ai-litres-([0-9a-f]+)-.*|\1|' <<<"$LIVE")
if git cat-file -e "$COMMIT^{commit}" 2>/dev/null && git diff --quiet "$COMMIT" HEAD -- src pom.xml; then
  echo "the program is the same as in $COMMIT, which is live: nothing to deploy"
  exit 0
fi

BUCKET=$(stack "Parameters[?ParameterKey=='CodeBucket'].ParameterValue")
KEY="lambda/ai-litres-$(git rev-parse --short HEAD)-$(sha256 <"$JAR" | cut -c1-12).jar"
PARAMETERS=("ParameterKey=CodeKey,ParameterValue=$KEY")
for NAME in $(stack 'Parameters[].ParameterKey'); do
  [ "$NAME" = CodeKey ] || PARAMETERS+=("ParameterKey=$NAME,UsePreviousValue=true")
done

echo "== $LIVE -> $KEY"
aws s3 cp --only-show-errors "$JAR" "s3://$BUCKET/$KEY"
aws cloudformation update-stack --stack-name "$STACK" --use-previous-template --capabilities CAPABILITY_IAM \
  --parameters "${PARAMETERS[@]}" >/dev/null
aws cloudformation wait stack-update-complete --stack-name "$STACK" || {
  aws cloudformation describe-stack-events --stack-name "$STACK" --max-items 30 --output text \
    --query "StackEvents[?contains(ResourceStatus, 'FAILED')].[LogicalResourceId, ResourceStatusReason]" >&2
  exit 1
}
URL=$(stack "Outputs[?OutputKey=='Url'].OutputValue")
curl -sS --fail --retry 5 --retry-all-errors -o /dev/null "${URL%/}/api/v1/books?limit=1"
echo "live: $URL"
