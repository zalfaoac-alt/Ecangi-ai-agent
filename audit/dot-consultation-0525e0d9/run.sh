#!/usr/bin/env bash
set -u -o pipefail
: "${EAGLE_AUDIT_CLASSPATH:?Set dependency paths}"
ROOT=$(git rev-parse --show-toplevel) || exit 2
P="$ROOT/audit/dot-consultation-0525e0d9"
S="$ROOT/app/src/main/java/org/ecangi/agent"
O=$(mktemp -d)
cp="$EAGLE_AUDIT_CLASSPATH"
status=0
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/key.jar" "$P/key/"*.kt "$S/GroqKeyStore.kt" || exit 2
java -cp "$cp:$O/key.jar" org.junit.runner.JUnitCore org.ecangi.agent.KeyStoreConsultTest || status=1
files=()
for f in OpenAiCompatibleProvider ProviderStream CompatibleFailure FreeFirstRoute DynamicProviderRoute HandoffReadScope BackupModel ModelExam DynamicProviderRegistry DynamicProviderHealth TrustedFreeContract FreeQuotaEvidence ProviderWire ProviderTurn; do files+=("$S/iaaa/provider/$f.kt"); done
java -cp "$cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$cp" -d "$O/route.jar" "$P/route/"*.kt "$S/iaaa/spend/SpendMeter.kt" "${files[@]}" || exit 2
java -cp "$cp:$O/route.jar" org.junit.runner.JUnitCore org.ecangi.agent.iaaa.provider.FreeConsultTest || status=1
exit "$status"
