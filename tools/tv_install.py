#!/usr/bin/env python3
"""Install the app on a TCL/FFALCON TV despite the firmware's ADB install verifier.

The TV's package installer rejects ADB/pm installs because the TCL InstallConfig
provider enables pmStrategy. We temporarily write config_content=false, install,
then restore the exact original JSON. Never reboot the TV while the config is
changed. The config is restored in a finally block and verified against the
original value. This is a local, reversible workaround, not a permanent change.
"""

import json
import os
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
APK = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "app/build/outputs/apk/debug/app-debug.apk"
SERIAL = sys.argv[2] if len(sys.argv) > 2 else "192.168.4.123:5555"
ADB = os.environ.get("ADB", "adb").split()
URI = "content://com.tcl.providers.config/InstallConfig"


def shell(command: str, timeout: int = 30) -> str:
    r = subprocess.run(ADB + ["-s", SERIAL, "shell", command], capture_output=True, text=True,
                       timeout=timeout)
    return (r.stdout + r.stderr).strip()


def query_config() -> str:
    out = shell(f"content query --uri {URI} --projection config_content")
    marker = "config_content="
    if marker not in out:
        raise RuntimeError("无法读取 TCL InstallConfig: " + out[-500:])
    value = out.split(marker, 1)[1].strip()
    return value


def set_config(value: str) -> None:
    # The content tool splits --bind on unescaped colons, including colons in
    # the JSON. Backslash-escape colons inside the value so it stays one value.
    bind = "config_content:s:" + value.replace(":", "\\:")
    remote = f"content update --uri {URI} --bind '{bind}'"
    out = shell(remote)
    if "ERROR" in out.upper():
        raise RuntimeError("写入 TCL InstallConfig 失败: " + out[-500:])
    shell("am force-stop com.android.packageinstaller", timeout=15)


def main() -> int:
    if not APK.is_file():
        raise SystemExit("APK not found: " + str(APK))
    original = query_config()
    parsed = json.loads(original)
    if not (isinstance(parsed, list) and parsed and parsed[0].get("enable") == "true"):
        raise SystemExit("当前 InstallConfig 不是原始启用状态，拒绝继续；请先恢复原始配置: " + original[:200])

    backup = ROOT / "tcl_install_config_original.json"
    backup.write_text(original, encoding="utf-8")
    print("original InstallConfig backed up to", backup)
    try:
        print("temporarily disabling TCL install verification...")
        set_config("false")
        r = subprocess.run(ADB + ["-s", SERIAL, "install", "-r", str(APK)], capture_output=True,
                           text=True, timeout=180)
        out = (r.stdout + r.stderr).strip()
        print(out[-1000:])
        if r.returncode != 0 or "Success" not in out:
            raise RuntimeError("安装失败")
    finally:
        print("restoring original InstallConfig...")
        set_config(original)
        restored = query_config()
        if restored != original:
            raise RuntimeError("InstallConfig 恢复不一致，请立即手动恢复: " + original[:200])
        print("InstallConfig restored and verified")
    return 0


if __name__ == "__main__":
    sys.exit(main())
