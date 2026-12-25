#!/usr/bin/env bash
set -eu -o pipefail
: "${EAGLE_AUDIT_CLASSPATH:?Specify dependency paths}"
ROOT=$(git rev-parse --show-toplevel)
P="$ROOT/audit/dot-primary-budget-d0f3c407"
S="$ROOT/app/src/main/java/org/ecangi/agent/iaaa/spend"
O=$(mktemp -d)
cp="$EAGLE_AUDIT_CLASSPATH"
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/out.jar" "$P"/*.kt "$S"/{SpendInterceptor,SpendMeter,StreamUsageTap}.kt
java -cp "$cp:$O/out.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.spend.PrimaryBudgetAudit
