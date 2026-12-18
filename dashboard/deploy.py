#!/usr/bin/env python3
"""Publish the dashboard to the Amplify app created by the CDK stack.

    python dashboard/deploy.py [--stack KohraAlert] [--region ap-south-1]

Reads the stack outputs (API URL, Amplify app id), writes config.js with the API URL,
zips the static files and uploads them as a manual Amplify deployment. Needs AWS
credentials for the same account and region as `cdk deploy`.
"""
import argparse
import io
import urllib.request
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
FILES = ["index.html", "style.css", "app.js", "lib.js", "corridor.json"]


def config_js(api_url: str) -> str:
    safe = api_url.rstrip("/").replace("\\", "").replace("'", "")
    return "// Written by dashboard/deploy.py\nwindow.KOHRA_CONFIG = { apiUrl: '" + safe + "' };\n"


def build_zip(api_url: str) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for name in FILES:
            z.write(HERE / name, name)
        z.writestr("config.js", config_js(api_url))
        for p in sorted((HERE / "demo").glob("*.json")):      # replay data stays available
            z.write(p, f"demo/{p.name}")
    return buf.getvalue()


def outputs(cf, stack: str) -> dict:
    stacks = cf.describe_stacks(StackName=stack)["Stacks"]
    return {o["OutputKey"]: o["OutputValue"] for o in stacks[0]["Outputs"]}


def main() -> None:
    import boto3
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--stack", default="KohraAlert")
    ap.add_argument("--region", default=None)
    args = ap.parse_args()
    cf = boto3.client("cloudformation", region_name=args.region)
    amp = boto3.client("amplify", region_name=args.region)
    out = outputs(cf, args.stack)
    app_id, api_url = out["AmplifyAppId"], out["ApiUrl"]
    dep = amp.create_deployment(appId=app_id, branchName="main")
    req = urllib.request.Request(dep["zipUploadUrl"], data=build_zip(api_url), method="PUT",
                                 headers={"Content-Type": "application/zip"})
    urllib.request.urlopen(req, timeout=60).read()                 # noqa: S310 (pre-signed AWS URL)
    amp.start_deployment(appId=app_id, branchName="main", jobId=dep["jobId"])
    domain = amp.get_app(appId=app_id)["app"]["defaultDomain"]
    print(f"deployed. open https://main.{domain}")


if __name__ == "__main__":
    main()
