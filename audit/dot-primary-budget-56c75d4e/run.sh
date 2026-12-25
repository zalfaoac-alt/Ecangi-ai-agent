#!/usr/bin/env bash
set -eu -o pipefail
: "${EAGLE_AUDIT_CLASSPATH:?Specify dependencies}"
ROOT=$(git rev-parse --show-toplevel)
P="$ROOT/audit/dot-primary-budget-56c75d4e"
S="$ROOT/app/src/main/java/org/ecangi/agent/iaaa/spend"
O=$(mktemp -d)
cp="$EAGLE_AUDIT_CLASSPATH"
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/out.jar" "$P"/*.kt "$S"/{SpendInterceptor,SpendMeter,StreamUsageTap,SpendBound}.kt
java -cp "$cp:$O/out.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.spend.PrimaryBudgetAudit
