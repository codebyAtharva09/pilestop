#!/usr/bin/env python3
"""Publish the operator dashboard to the Amplify app that the CDK stack created.

    npm run build -w dashboard
    python scripts/deploy_dashboard.py --dry-run     # build the zip and list it; publishes nothing
    python scripts/deploy_dashboard.py               # publish

PUBLISHING MAKES A PUBLIC WEB PAGE. Anyone with the link can watch live incidents (where a vehicle stopped, and the
decision log with shortened anonymous ids), because the dashboard signs in without a login (demo grade). Publish
only when you mean to, and use replayed drives, not anyone's real location.

It needs AWS credentials for the account and region used for `cdk deploy`.
"""
import argparse
import io
import sys
import urllib.request
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from write_config import build_config, output  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
DIST = ROOT / "dashboard" / "dist"


def build_zip(dist: Path, config_json: str) -> bytes:
    """The built site plus the config.json for THIS stack (whatever config the build folder held is ignored)."""
    if not (dist / "index.html").exists():
        raise SystemExit(f"{dist} has no index.html: run `npm run build -w dashboard` first")
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for p in sorted(dist.rglob("*")):
            name = p.relative_to(dist).as_posix()
            if p.is_file() and name != "config.json":
                z.write(p, name)
        z.writestr("config.json", config_json)
    return buf.getvalue()


def main() -> int:
    import json

    import boto3
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--stack", default="KohraAlert")
    ap.add_argument("--region", default="ap-south-1")
    ap.add_argument("--dry-run", action="store_true", help="build the zip and list it; upload nothing")
    args = ap.parse_args()

    cf = boto3.client("cloudformation", region_name=args.region)
    outs = {o["OutputKey"]: o["OutputValue"] for o in cf.describe_stacks(StackName=args.stack)["Stacks"][0]["Outputs"]}
    _, dash = build_config(outs)
    data = build_zip(DIST, json.dumps(dash, indent=2) + "\n")
    if args.dry_run:
        for n in zipfile.ZipFile(io.BytesIO(data)).namelist():
            print(n)
        print(f"{len(data) / 1024:.0f} KB, nothing published (--dry-run)")
        return 0

    app_id = output(outs, "AmplifyAppId")
    amp = boto3.client("amplify", region_name=args.region)
    dep = amp.create_deployment(appId=app_id, branchName="main")
    req = urllib.request.Request(dep["zipUploadUrl"], data=data, method="PUT", headers={"Content-Type": "application/zip"})
    urllib.request.urlopen(req, timeout=120).read()                 # noqa: S310 (pre-signed AWS URL)
    amp.start_deployment(appId=app_id, branchName="main", jobId=dep["jobId"])
    print(f"published: https://main.{amp.get_app(appId=app_id)['app']['defaultDomain']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
