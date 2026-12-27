#!/usr/bin/env python3
"""Allow CastBridge in TCL's AppBootPolicy whitelist (TCL Android TV 11).

The visible "安全卫士 > 权限管理 > 应用自动启动" switch sets TCL's appops
APP_AUTO_START, which makes BOOT_COMPLETED delivery work in manual mode, but
TCL's system_server TclAppBoot injector still blocks startForeground() for
packages absent from AppBootPolicy's service whitelists.  TclAppBoot reads
project "AppBootPolicy" from content provider com.tcl.providers.config.

This tool backs up the exact current config_content, adds only
dev.dsh.castbridge to the package lists below, writes the JSON back and reads
it back for verification.  It does not reboot the TV.  TCL may overwrite this
policy from its cloud service; run status/apply again after firmware updates.

Usage: tcl_appboot_whitelist.py [--serial 192.168.4.123:5555] status|apply|restore
"""

import json
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ADB = os.environ.get("ADB", "adb").split()
SERIAL = "192.168.4.123:5555"
URI = "content://com.tcl.providers.config/AppBootPolicy"
PACKAGE = "dev.dsh.castbridge"
BACKUP = ROOT / "tcl_appboot_policy_original.json"
APPLIED = ROOT / "tcl_appboot_policy_applied.json"
LIST_FIELDS = (
    "autoStartWhiteList",
    "assocStartWhiteList",
    "serviceStartForegroundWhiteList",
    "startServiceWhiteList",
    "restartServiceWhiteList",
)


def shell(command: str, timeout: int = 40) -> str:
    r = subprocess.run(ADB + ["-s", SERIAL, "shell", command],
                       capture_output=True, text=True, timeout=timeout)
    return (r.stdout + r.stderr).strip()


def query_config() -> str:
    out = shell(f"content query --uri {URI} --projection config_content")
    marker = "config_content="
    if marker not in out:
        raise RuntimeError("cannot read AppBootPolicy: " + out[-800:])
    return out.split(marker, 1)[1].strip()


def set_config(value: str) -> None:
    # content update splits --bind on unescaped colon; the policy is JSON.
    bind = "config_content:s:" + value.replace(":", "\\:")
    out = shell(f"content update --uri {URI} --bind '{bind}'")
    if "ERROR" in out.upper() or "Exception" in out:
        raise RuntimeError("write AppBootPolicy failed: " + out[-800:])


def policy_with_package(value: str) -> str:
    data = json.loads(value)
    if not isinstance(data, list) or not data:
        raise RuntimeError("unexpected AppBootPolicy shape")
    policy = data[0]
    for field in LIST_FIELDS:
        obj = policy.setdefault(field, {"packageName": []})
        names = obj.setdefault("packageName", [])
        if PACKAGE not in names:
            names.append(PACKAGE)
    return json.dumps(data, ensure_ascii=False, separators=(",", ":"))


def main() -> int:
    args = sys.argv[1:]
    global SERIAL
    if "--serial" in args:
        i = args.index("--serial")
        SERIAL = args[i + 1]
        del args[i:i + 2]
    action = args[0] if args else "status"

    current = query_config()
    current_obj = json.loads(current)
    if action == "status":
        p = current_obj[0]
        print("version", p.get("version"), "enable", p.get("enable"))
        for field in LIST_FIELDS:
            print(field, p.get(field, {}).get("packageName", []))
        return 0

    if action == "apply":
        if not BACKUP.exists():
            BACKUP.write_text(current, encoding="utf-8")
            print("original backed up to", BACKUP)
        target = policy_with_package(current)
        if target == current:
            print("already whitelisted; no write")
            return 0
        APPLIED.write_text(target, encoding="utf-8")
        set_config(target)
        after = json.loads(query_config())
        if after != json.loads(target):
            # Restore rather than leave a partially understood policy.
            set_config(current)
            raise SystemExit("verification failed; original AppBootPolicy restored")
        print("AppBootPolicy updated and verified; reboot required")
        return 0

    if action == "restore":
        if not BACKUP.is_file():
            raise SystemExit("no backup at " + str(BACKUP))
        original = BACKUP.read_text(encoding="utf-8")
        set_config(original)
        if json.loads(query_config()) != json.loads(original):
            raise SystemExit("restore verification failed")
        print("original AppBootPolicy restored; reboot required")
        return 0

    raise SystemExit("usage: status|apply|restore")


if __name__ == "__main__":
    raise SystemExit(main())
