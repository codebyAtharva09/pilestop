#!/usr/bin/env bash
# Deploy Kohra Alert from AWS CloudShell in ap-south-1 (Mumbai). Your credentials stay inside AWS.
#
#   1. Open CloudShell in ap-south-1. Actions > Upload file > the repo zip (or git clone the repo).
#   2. unzip pilestop.zip -d pilestop && cd pilestop
#   3. bash scripts/cloudshell_deploy.sh            (add --checks-only to run only the go/no-go checks)
#
# It runs the go/no-go checks first and stops before deploying if a service the demo needs is missing.
set -euo pipefail

REGION="${AWS_REGION:-ap-south-1}"
CHECKS_ONLY="${1:-}"
ok()   { printf '  \033[32mOK\033[0m   %s\n' "$1"; }
bad()  { printf '  \033[31mFAIL\033[0m %s\n' "$1"; FAILED=1; }
warn() { printf '  \033[33mWARN\033[0m %s\n' "$1"; }
FAILED=0

echo "== Kohra Alert deploy, region $REGION"
[ "$REGION" = "ap-south-1" ] || warn "the plan assumes ap-south-1 (Mumbai); you are in $REGION"
ACCOUNT=$(aws sts get-caller-identity --query Account --output text)
echo "   account: ${ACCOUNT:0:4}******** (hidden)"

echo "== Go/no-go checks"
node_major=$(node -v | sed 's/v\([0-9]*\).*/\1/')
[ "$node_major" -ge 18 ] && ok "Node.js $(node -v)" || bad "Node.js 18+ needed (found $(node -v))"

if aws polly synthesize-speech --region "$REGION" --voice-id Kajal --engine neural --language-code en-IN --output-format mp3 --text "test" /tmp/kohra_polly.mp3 >/dev/null 2>&1; then
  ok "Polly neural voice Kajal (Indian English) is available (test G3)"
else
  bad "Polly Kajal (neural, en-IN) not available: switch on the account's advanced features or pick another region"
fi

POLICY_ENGINE=avp
if aws verifiedpermissions list-policy-stores --region "$REGION" --max-results 1 >/dev/null 2>&1; then
  ok "Verified Permissions answers in $REGION"
else
  warn "Verified Permissions needs a subscription on this account: using the same Cedar policies with the open-source Cedar engine in the Lambdas (policyEngine=local)"
  POLICY_ENGINE=local
fi

if aws iot describe-endpoint --endpoint-type iot:Data-ATS --region "$REGION" --query endpointAddress --output text >/dev/null 2>&1; then
  ok "IoT Core endpoint exists"
else
  bad "IoT Core is not available"
fi

# SnapToRoads on two points on the dme-nuh corridor (test G4). The emergency switch -c snapMode=off exists if it fails.
SNAP_ARGS='{"TracePoints":[{"Position":[76.99726,28.10650],"Timestamp":"2026-12-19T01:00:00Z","Speed":75},{"Position":[76.99735,28.10668],"Timestamp":"2026-12-19T01:00:01Z","Speed":75}],"TravelMode":"Car","SnapRadius":50}'
SNAP_MODE=required
if aws geo-routes snap-to-roads --region "$REGION" --cli-input-json "$SNAP_ARGS" --query 'SnappedTracePoints[-1].Confidence' --output text >/tmp/snap.txt 2>/tmp/snap.err; then
  ok "SnapToRoads answers (confidence of the last point: $(cat /tmp/snap.txt))"
else
  warn "SnapToRoads failed: $(head -c 200 /tmp/snap.err). Deploying with the emergency switch snapMode=off (say so in the README and video)"
  SNAP_MODE=off
fi

if [ "$FAILED" = 1 ]; then echo; echo "Stopping: fix the FAIL lines above first."; exit 1; fi
[ "$CHECKS_ONLY" = "--checks-only" ] && { echo "Checks done (--checks-only)."; exit 0; }

echo "== Install (infra only: the Lambdas are bundled from source by esbuild)"
npm ci --workspace infra --include-workspace-root --no-audit --no-fund

echo "== CDK bootstrap (one time per account and region)"
(cd infra && npx cdk bootstrap "aws://$ACCOUNT/$REGION")

echo "== Deploy"
(cd infra && npx cdk deploy KohraAlert --require-approval never -c snapMode="$SNAP_MODE" -c policyEngine="$POLICY_ENGINE" --outputs-file ../cdk-outputs.json)

echo "== Outputs"
python3 - <<'PY'
import json
o = json.load(open("cdk-outputs.json"))["KohraAlert"]
for k in sorted(o):
    v = o[k]
    if k in ("PolicyIds",):
        v = f"{len(json.loads(v))} policies"
    print(f"   {k}: {v}")
PY

echo "== Post-deploy checks"
if [ "$POLICY_ENGINE" = "avp" ]; then
  STORE=$(python3 -c 'import json;print(json.load(open("cdk-outputs.json"))["KohraAlert"]["PolicyStoreId"])')
  N=$(aws verifiedpermissions list-policies --region "$REGION" --policy-store-id "$STORE" --query 'length(policies)' --output text)
  [ "$N" = "8" ] && ok "8 Cedar policies in the policy store" || bad "expected 8 Cedar policies, found $N"
else
  ok "Cedar policies bundled with the Lambdas (open-source engine)"
fi
for r in kohra_pos kohra_stop kohra_ack; do
  aws iot get-topic-rule --rule-name "$r" --region "$REGION" >/dev/null 2>&1 && ok "IoT rule $r" || bad "IoT rule $r missing"
done
echo
echo "Done. Next: python3 scripts/write_config.py, then the laptop cloud test or the two phones."
