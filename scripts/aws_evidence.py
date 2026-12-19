#!/usr/bin/env python3
"""Write docs/AWS_EVIDENCE.md from the DEPLOYED stack (read only: it lists and reads, never changes anything).

    python scripts/aws_evidence.py > docs/AWS_EVIDENCE.md

Shows judges what is really running in the account. Account ids, endpoints and the API address are masked before
anything is printed, and no secret is ever read.
"""
import datetime
import json
import re
import sys
import urllib.request
from collections import Counter

REGION = "ap-south-1"


def mask(text: str) -> str:
    """Remove anything that identifies the account or an endpoint."""
    text = re.sub(r"[a-z]{2}-[a-z]+-\d:[0-9a-f]{8}-[0-9a-f-]{27}", "<identity-pool-id>", text)   # before the account rule: a UUID can end in 12 digits
    text = re.sub(r"\b\d{12}\b", "<account-id>", text)
    text = re.sub(r"[a-z0-9]{10,}-ats\.iot\.[a-z0-9-]+\.amazonaws\.com", "<iot-endpoint>", text)
    text = re.sub(r"[a-z0-9]{10}\.execute-api\.[a-z0-9-]+\.amazonaws\.com", "<api-id>.execute-api.REGION.amazonaws.com", text)
    return text


def table(rows: list[list], head: list[str]) -> str:
    out = ["| " + " | ".join(head) + " |", "|" + "---|" * len(head)]
    out += ["| " + " | ".join(str(c) for c in r) + " |" for r in rows]
    return "\n".join(out)


def main() -> int:
    import boto3
    cf, lam, iot, cw = (boto3.client(s, region_name=REGION) for s in ("cloudformation", "lambda", "iot", "cloudwatch"))
    ddb, s3, sfn = boto3.client("dynamodb", region_name=REGION), boto3.client("s3", region_name=REGION), boto3.client("stepfunctions", region_name=REGION)
    res = cf.describe_stack_resources(StackName="KohraAlert")["StackResources"]
    stack = cf.describe_stacks(StackName="KohraAlert")["Stacks"][0]
    kinds = Counter(r["ResourceType"] for r in res if not r["ResourceType"].startswith("Custom::") and r["ResourceType"] != "AWS::CDK::Metadata")
    now = datetime.datetime.now(datetime.timezone.utc)

    print("# AWS evidence\n")
    print(f"Read from the deployed stack `KohraAlert` in `{REGION}` on {now:%d %b %Y %H:%M} UTC by `scripts/aws_evidence.py` (read only). "
          "Account ids, endpoints and the API address are masked.\n")
    print(f"Stack status: **{stack['StackStatus']}**, last updated {stack.get('LastUpdatedTime', stack['CreationTime']):%d %b %Y %H:%M} UTC.\n")
    print("This is a snapshot of the account at the time above. It shows what is deployed, not what is in the repository: compare the "
          "last-updated time with the latest commit, and regenerate it after any deploy.\n")

    print("## What is deployed\n")
    print(table(sorted(([k.replace("AWS::", ""), v] for k, v in kinds.items())), ["Resource type", "Count"]) + "\n")

    print("## Lambda functions\n")
    names = [r["PhysicalResourceId"] for r in res if r["ResourceType"] == "AWS::Lambda::Function" and "-Fn" in r["PhysicalResourceId"]]
    rows = []
    for n in sorted(names):
        c = lam.get_function_configuration(FunctionName=n)
        role = re.sub(r"^.*-Fn([A-Za-z]+?)[0-9A-F]{8}-.*$", r"\1", n)
        rows.append([role, c["Runtime"], f"{c['MemorySize']} MB", f"{c['Timeout']} s", f"{c['CodeSize'] // 1024} KB", c["LastModified"][:10]])
    print(table(rows, ["Function", "Runtime", "Memory", "Timeout", "Code size", "Last changed"]) + "\n")
    print("(Two more functions are CDK helpers for the S3 clean-up and the IoT endpoint lookup, left out here.)\n")

    print("## IoT rules (what every phone message passes through)\n")
    for r in sorted(iot.list_topic_rules()["rules"], key=lambda x: x["ruleName"]):
        if r["ruleName"].startswith("kohra_"):
            sql = iot.get_topic_rule(ruleName=r["ruleName"])["rule"]["sql"]
            print(f"- `{r['ruleName']}`: `{sql}`")
    print()

    print("## DynamoDB tables\n")
    rows = []
    for r in sorted(res, key=lambda x: x["LogicalResourceId"]):
        if r["ResourceType"] == "AWS::DynamoDB::Table":
            d = ddb.describe_table(TableName=r["PhysicalResourceId"])["Table"]
            ttl = ddb.describe_time_to_live(TableName=r["PhysicalResourceId"])["TimeToLiveDescription"].get("TimeToLiveStatus", "-")
            rows.append([re.sub(r"^Data(.*?)[A-F0-9]{8}$", r"\1", r["LogicalResourceId"]), d["BillingModeSummary"]["BillingMode"], d["ItemCount"], ttl])
    print(table(rows, ["Table", "Billing", "Items (approximate)", "Expiry (TTL)"]) + "\n")
    print("DynamoDB refreshes the item count about every six hours, so it can lag. Positions expire after 5 minutes, so it is usually near zero.\n")

    print("## Alarms\n")
    al = [a for a in cw.describe_alarms(AlarmNamePrefix="KohraAlert")["MetricAlarms"]]
    print(f"{len(al)} alarms: {dict(Counter(a['StateValue'] for a in al))}.\n")
    print(table(sorted([[re.sub(r"^KohraAlert-Ops(.+?)[0-9A-F]{8}-\w+$", r"\1", a["AlarmName"]), a["StateValue"]] for a in al]), ["Alarm", "State"]) + "\n")

    print("## Step Functions\n")
    for r in res:
        if r["ResourceType"] == "AWS::StepFunctions::StateMachine":
            ex = sfn.list_executions(stateMachineArn=r["PhysicalResourceId"], maxResults=100)["executions"]
            print(f"State machine type STANDARD; the last {len(ex)} executions: {dict(Counter(e['status'] for e in ex))}.\n")

    print("## Archive bucket\n")
    for r in res:
        if r["ResourceType"] == "AWS::S3::Bucket":
            objs = s3.list_objects_v2(Bucket=r["PhysicalResourceId"], Prefix="decisions/").get("Contents", [])
            lc = s3.get_bucket_lifecycle_configuration(Bucket=r["PhysicalResourceId"])["Rules"][0]["Expiration"]
            pab = s3.get_public_access_block(Bucket=r["PhysicalResourceId"])["PublicAccessBlockConfiguration"]
            print(f"{len(objs)} hourly files, {sum(o['Size'] for o in objs) // 1024} KB; files expire after {lc['Days']} days; all four public-access blocks on: {all(pab.values())}.\n")

    print("## Public read-only API (live answer)\n")
    api = next(v for k, v in {o["OutputKey"]: o["OutputValue"] for o in stack["Outputs"]}.items() if "ApiUrl" in k)
    try:
        body = json.loads(urllib.request.urlopen(api + "/status", timeout=15).read())
        print("`GET /status` returned:\n\n```json\n" + json.dumps(body, indent=2)[:1500] + "\n```\n")
    except Exception as e:                                         # pragma: no cover
        print(f"`GET /status` could not be read: {type(e).__name__}\n")

    print("## How to check this yourself\n")
    print("```\naws cloudformation describe-stack-resources --stack-name KohraAlert --region ap-south-1\npython scripts/cloud_smoke.py\npython scripts/abuse_check.py\npython scripts/load_test.py\n```")
    return 0


if __name__ == "__main__":
    import io
    buf = io.StringIO()
    real, sys.stdout = sys.stdout, buf
    try:
        code = main()
    finally:
        sys.stdout = real
    sys.stdout.write(mask(buf.getvalue()))
    sys.exit(code)
