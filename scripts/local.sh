#!/usr/bin/env bash
# Runs the whole service on http://localhost:8080 over DynamoDB Local, in memory. The owner's key is "local".
#   AI_LITRES_KEY=local scripts/import.sh http://localhost:8080 <file.json>
set -euo pipefail
cd "$(dirname "$0")/.."
mvn -B -q test-compile dependency:build-classpath -Dmdep.outputFile=target/classpath.txt -Dmdep.includeScope=test
export DDB_LOCAL_TELEMETRY=0
exec java -cp "target/test-classes:target/classes:$(cat target/classpath.txt)" org.krmdemo.litres.LocalServer
