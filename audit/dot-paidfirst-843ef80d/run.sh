#!/usr/bin/env bash
set -u -o pipefail
: "${EAGLE_AUDIT_CLASSPATH:?Set dependency paths}"
ROOT=$(git rev-parse --show-toplevel)
P="$ROOT/audit/dot-paidfirst-843ef80d"
S="$ROOT/app/src/main/java/org/ecangi/agent/iaaa"
O=$(mktemp -d)
cp="$EAGLE_AUDIT_CLASSPATH"
files=()
for f in OpenAiCompatibleProvider ProviderStream CompatibleFailure FreeFirstRoute DynamicProviderRoute HandoffReadScope BackupModel ModelExam DynamicProviderRegistry DynamicProviderHealth TrustedFreeContract FreeQuotaEvidence ProviderWire ProviderTurn PaidFirstRoute ProviderMode BackupRoute; do files+=("$S/provider/$f.kt"); done
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/out.jar" "$P"/*.kt "$S/spend/SpendMeter.kt" "$S/modules/WorkLease.kt" "$S/GeminiFallbackProvider.kt" "$S/../cleanv2/components/ModeText.kt" "${files[@]}"
status=0
java -cp "$cp:$O/out.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.provider.PaidModeRouteAudit || status=1
java -cp "$cp:$O/out.jar" org.junit.runner.JUnitCore org.ecangi.agent.cleanv2.components.ModeControlAudit || status=1
exit "$status"
