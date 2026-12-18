#!/usr/bin/env python3
"""Write config.json for the app and the dashboard from the CDK stack outputs (run after `cdk deploy`).

    python scripts/write_config.py [--stack KohraAlert] [--region ap-south-1]
    python scripts/write_config.py --outputs-file cdk-outputs.json      # no AWS call

No secrets are involved: the endpoint and identity pool ids are public values, and the app gets short-lived
credentials from Cognito at run time. The files are git-ignored: they describe YOUR account.
"""
import argparse
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def output(outputs: dict, name: str) -> str:
    """CDK names an output declared inside a construct "<Construct><name><8 hex digits>", a stack-level one "<name>"."""
    pattern = re.compile(rf"(?:Iot|Hosting)?{name}(?:[0-9A-F]{{8}})?")
    hits = [v for k, v in outputs.items() if pattern.fullmatch(k)]
    if len(hits) != 1:
        raise SystemExit(f"expected exactly one stack output called {name}, found {len(hits)}: is the stack deployed?")
    return hits[0]


def build_config(outputs: dict) -> tuple[dict, dict]:
    region, endpoint = output(outputs, "Region"), output(outputs, "IotEndpoint")
    app = {"region": region, "iotEndpoint": endpoint, "identityPoolId": output(outputs, "IdentityPoolId")}
    dash = {"region": region, "iotEndpoint": endpoint, "identityPoolId": output(outputs, "DashIdentityPoolId")}
    return app, dash


def main() -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--stack", default="KohraAlert")
    ap.add_argument("--region", default="ap-south-1")
    ap.add_argument("--outputs-file", type=Path, help="the file written by `cdk deploy --outputs-file`")
    args = ap.parse_args()
    if args.outputs_file:
        outs = json.loads(args.outputs_file.read_text(encoding="utf-8"))[args.stack]
    else:
        import boto3
        cf = boto3.client("cloudformation", region_name=args.region)
        outs = {o["OutputKey"]: o["OutputValue"] for o in cf.describe_stacks(StackName=args.stack)["Stacks"][0]["Outputs"]}
    app, dash = build_config(outs)
    for path, cfg in ((ROOT / "android/app/src/main/assets/config.json", app), (ROOT / "dashboard/public/config.json", dash)):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(cfg, indent=2) + "\n", encoding="utf-8", newline="\n")
        print(f"wrote {path.relative_to(ROOT)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
