"""
Copy-paste detection with PMD's CPD.

Finds runs of identical code (tokens, so renamed variables still match) and
lists them largest first. PMD is fetched on first use into ~/.mybin/_tools,
or taken from PMD_HOME. --max N fails when more than N duplicates are found,
so CI can hold the count where it is while the backlog is worked down.
"""

import csv
import io
import os
import platform
import subprocess
import sys
import urllib.request
import zipfile
from pathlib import Path

PMD_VERSION = "7.30.0"
PMD_URL = ("https://github.com/pmd/pmd/releases/download/pmd_releases/"
           f"{PMD_VERSION}/pmd-dist-{PMD_VERSION}-bin.zip")


def configure_cpd_parser(subparsers):
    p = subparsers.add_parser("cpd", help="Find copy-pasted code with PMD CPD")
    p.add_argument("--tokens", type=int, default=100, help="Smallest duplicate to report, in tokens (default 100)")
    p.add_argument("--dir", action="append", help="Source folder to scan (default src/main/java); repeatable")
    p.add_argument("--max", type=int, help="Fail when more than this many duplicates are found")
    p.add_argument("--top", type=int, default=30, help="How many duplicates to list (default 30)")
    return p


def _pmd_home() -> Path:
    if os.environ.get("PMD_HOME"):
        return Path(os.environ["PMD_HOME"])
    home = Path.home() / ".mybin" / "_tools" / f"pmd-bin-{PMD_VERSION}"
    if not home.exists():
        print(f"Fetching PMD {PMD_VERSION}...")
        with urllib.request.urlopen(PMD_URL) as r:
            zipfile.ZipFile(io.BytesIO(r.read())).extractall(home.parent)
    return home


def _pmd(home: Path) -> list:
    if platform.system() == "Windows":
        return [str(home / "bin" / "pmd.bat")]
    script = home / "bin" / "pmd"
    script.chmod(0o755)
    return [str(script)]


def handle_cpd_command(args, env) -> int:
    root = Path(env.project_root) if hasattr(env, "project_root") else Path.cwd()
    dirs = args.dir or ["src/main/java"]
    cmd = _pmd(_pmd_home()) + ["cpd", "--minimum-tokens", str(args.tokens), "--language", "java",
                               "--format", "csv", "--no-fail-on-violation"]
    for d in dirs:
        cmd += ["--dir", str(root / d)]
    run = subprocess.run(cmd, capture_output=True, text=True, cwd=root)
    rows = list(csv.reader(io.StringIO(run.stdout)))[1:]
    if run.returncode != 0 and not rows:
        print(run.stderr or run.stdout, file=sys.stderr)
        return run.returncode

    rows.sort(key=lambda r: int(r[1]), reverse=True)
    for r in rows[:args.top]:
        lines, tokens, count = r[0], r[1], int(r[2])
        places = [f"{_rel(r[4 + 2 * i], root)}:{r[3 + 2 * i]}" for i in range(count)]
        print(f"{tokens:>5} tokens, {lines:>3} lines  " + "  ==  ".join(places))
    if len(rows) > args.top:
        print(f"... and {len(rows) - args.top} more")
    print(f"\n{len(rows)} duplicates of {args.tokens}+ tokens in {', '.join(dirs)}")
    if args.max is not None and len(rows) > args.max:
        print(f"FAILED: more than {args.max}", file=sys.stderr)
        return 1
    return 0


def _rel(path: str, root: Path) -> str:
    try:
        rel = Path(path).resolve().relative_to(root.resolve())
    except ValueError:
        return path
    return str(rel).replace("\\", "/").removeprefix("src/main/java/com/excudo/")
