#!/usr/bin/env python3
"""Run the native Swing UI smoke in separate disposable profiles; never use real user data."""
import argparse
import os
from pathlib import Path
import platform
import subprocess
import sys
import tempfile

def main():
    # Hosted Windows stdout can default to cp1252 even though the Java log is UTF-8.
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser()
    parser.add_argument("--classpath-file", default="target/classic-test-classpath.txt")
    parser.add_argument("--output", default="target/classic-ui-check")
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    output = (root / args.output).resolve()
    if not output.is_relative_to((root / "target").resolve()):
        raise SystemExit("Output must be within generated target directory")
    classpath = os.pathsep.join([str(root / "target/test-classes"), str(root / "target/classes"),
                                 (root / args.classpath_file).read_text(encoding="utf-8-sig").strip()])
    for theme, size in [("Flat macOS Light", 14), ("Flat macOS Dark", 12)]:
        dest = output / ("light" if theme.endswith("Light") else "dark")
        dest.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="wepush-classic-native-ui-") as scratch:
            base = Path(scratch).resolve()
            home = base / "home"
            config = home / ".WePush5/config/config.setting"
            config.parent.mkdir(parents=True)
            config.write_text("fontSizeInit=true\n[setting.normal]\nautoCheckUpdate=false\nautoDownloadUpdate=false\n"
                              "useTray=false\ndefaultMaxWindow=false\n[setting.appearance]\n"
                              f"theme={theme}\nfontSize={size}\n[ai.integration]\nenabled=false\n"
                              "[push]\ndryRun=true\n[msg]\nmsgType=13\n", encoding="utf-8")
            command = ["java", f"-Duser.home={home}", "-Djava.awt.headless=false",
                       "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=1",
                       "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=1"]
            if platform.system() == "Darwin":
                command += ["-Dapple.awt.UIElement=true"]
            command += ["-cp", classpath, "com.fangxuele.tool.push.ui.ClassicNativeUiSmoke",
                        str(base), str(dest)]
            env = {k: v for k, v in os.environ.items()
                   if k not in {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"}}
            env["HOME"] = str(home)
            with (dest / "smoke.log").open("w", encoding="utf-8") as log:
                result = subprocess.run(command, env=env, cwd=root, stdout=log, stderr=subprocess.STDOUT,
                                        timeout=110)
            print(theme, (dest / "smoke.log").read_text(encoding="utf-8", errors="replace")[-1800:])
            if result.returncode:
                raise SystemExit(f"Native UI smoke failed: {theme}; {dest / 'smoke.log'}")

if __name__ == "__main__":
    main()
