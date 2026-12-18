#!/usr/bin/env python3
"""Write config.json for the app and the dashboard from the CDK stack outputs (run after `cdk deploy`).

    python scripts/write_config.py [--stack KohraAlert] [--region ap-south-1]

No secrets are involved: the endpoint and identity pool ids are public values, and the app gets short-lived
credentials from Cognito at run time. The files are git-ignored: they describe YOUR account.
"""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def build_config(outputs: dict) -> tuple[dict, dict]:
    app = {"region": outputs["Region"], "iotEndpoint": outputs["IotEndpoint"], "identityPoolId": outputs["IdentityPoolId"]}
    dash = {"region": outputs["Region"], "iotEndpoint": outputs["IotEndpoint"], "identityPoolId": outputs["DashIdentityPoolId"]}
    return app, dash


def main() -> int:
    import boto3
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--stack", default="KohraAlert")
    ap.add_argument("--region", default="ap-south-1")
    args = ap.parse_args()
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
