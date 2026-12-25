#!/usr/bin/env bash
set -u -o pipefail
: "${EAGLE_AUDIT_CLASSPATH:?Specify dependencies from README}"
ROOT=$(git rev-parse --show-toplevel) || exit 2
P="$ROOT/audit/dot-part1-23336dd4"
S="$ROOT/app/src/main/java/org/ecangi/agent"
O=$(mktemp -d)
cp="$EAGLE_AUDIT_CLASSPATH"
common=( "$S"/iaaa/modules/{ModuleRegistry,ModulePermit,ModuleStateFile,AgentModule,ModuleAuditLog}.kt "$S"/iaaa/screen/{ScreenModule,ScreenPolicy,OwnerStopDecision,EnableService}.kt "$S/iaaa/ToolContracts.kt" )
status=0
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/reg.jar" "$P"/registry/*.kt "${common[@]}" "$S"/iaaa/personal/{PersonalModule,PersonalData,EagleNotificationListener}.kt || exit 2
java -cp "$cp:$O/reg.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.screen.ReconnectTest org.ecangi.agent.iaaa.modules.RegistryDurabilityTest org.ecangi.agent.iaaa.modules.StopAllRecoveryTest || status=1
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/sched.jar" "$P"/schedule/*.kt "${common[@]}" "$S"/iaaa/schedule/{ScheduleModule,ScheduleStore,ScheduledWorker,DailyWork}.kt || exit 2
java -cp "$cp:$O/sched.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.schedule.ScheduleRevocationTest || status=1
java -cp "$cp:$O/sched.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.schedule.ScheduleInFlightRevocationTest || status=1
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/key.jar" "$P"/key/*.kt "$S"/{GroqKeyStore,SealedKeyVault}.kt || exit 2
java -cp "$cp:$O/key.jar" org.junit.runner.JUnitCore org.ecangi.agent.KeyStoreConsultTest || status=1
java -cp "$cp:$O/key.jar" org.junit.runner.JUnitCore org.ecangi.agent.KeyVaultTransientTest || status=1
exit "$status"
