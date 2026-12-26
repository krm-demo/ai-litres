#!/usr/bin/env bash
# Uploads the pictures of a folder (scripts/pictures.py) to the bucket of the stack ai-litres. Only new files are sent;
# nothing is deleted. Uses the current AWS CLI profile (AWS_PROFILE).
#
#   scripts/upload-pictures.sh <folder>
set -euo pipefail

DIR="${1:?usage: scripts/upload-pictures.sh <folder>}"
BUCKET=$(aws cloudformation describe-stacks --region us-east-1 --stack-name ai-litres \
  --query "Stacks[0].Outputs[?OutputKey=='PicturesBucket'].OutputValue" --output text)
# A file never changes under its name, so the size is enough to compare, and everybody may keep it for a year.
aws s3 sync "$DIR/pictures" "s3://$BUCKET/pictures" --region us-east-1 --size-only --no-progress \
  --exclude '*' --include '*.webp' --content-type image/webp --cache-control 'public, max-age=31536000, immutable'
