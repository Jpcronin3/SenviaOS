#!/usr/bin/env python3
'''SenviaOS v1.2.9 Android Magisk agent_daemon.'''
import argparse
import os
import time

def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--branch", default="android-magisk")
    ap.add_argument("--pid-file", default="/data/adb/senvia/run/agent_daemon.pid")
    ap.add_argument("--once", action="store_true")
    args = ap.parse_args()
    os.makedirs(os.path.dirname(args.pid_file), exist_ok=True)
    with open(args.pid_file, "w", encoding="utf-8") as f:
        f.write(str(os.getpid()))
    print(f"agent_daemon v1.2.9 running on {args.branch}")
    if args.once:
        return 0
    time.sleep(0.1)
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
