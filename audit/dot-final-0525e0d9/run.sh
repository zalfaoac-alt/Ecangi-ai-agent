#!/usr/bin/env bash
set -u -o pipefail
: "${EAGLE_AUDIT_CLASSPATH:?Set colon-separated dependency paths as described in README}"
ROOT=$(git rev-parse --show-toplevel) || exit 2
P="$ROOT/audit/dot-final-0525e0d9"
S="$ROOT/app/src/main/java/org/ecangi/agent/iaaa"
O=$(mktemp -d)
cp="$EAGLE_AUDIT_CLASSPATH"
common=( "$S"/modules/{ModuleRegistry,AgentModule,ModuleAuditLog}.kt "$S"/screen/{ScreenModule,ScreenPolicy,OwnerStopDecision,EnableService}.kt "$S/ToolContracts.kt" )
status=0
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/registry.jar" "$P"/registry/*.kt "${common[@]}" "$S"/personal/{PersonalModule,PersonalData,EagleNotificationListener}.kt || exit 2
java -cp "$cp:$O/registry.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.screen.ReconnectTest org.ecangi.agent.iaaa.modules.RegistryDurabilityTest org.ecangi.agent.iaaa.modules.StopAllRecoveryTest || status=1
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/schedule.jar" "$P"/schedule/*.kt "${common[@]}" "$S"/schedule/{ScheduleModule,ScheduleStore,ScheduledWorker}.kt || exit 2
java -cp "$cp:$O/schedule.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.schedule.ScheduleRevocationTest || status=1
exit "$status"
