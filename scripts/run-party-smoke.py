#!/usr/bin/env python3
"""Run the two emulator actors, starting the guest as soon as the host emits its code.

Build/install app-debug.apk and app-debug-androidTest.apk on emulator-5554 and emulator-5556
first. Set WATCHPARTY_ADB if platform-tools is not on PATH. Logs go to out/party-qa.
"""
import os
from pathlib import Path
import queue
import re
import subprocess
import threading
import time

adb = os.environ.get("WATCHPARTY_ADB", "adb")
output = Path("out/party-qa")
output.mkdir(parents=True, exist_ok=True)
component = "com.imluckii.watchparty.nativeapp.test/androidx.test.runner.AndroidJUnitRunner"
test = "com.imluckii.watchparty.NativePartyPlaybackTest"
events = queue.Queue()
logcats = []
actors = {}
files = []


def actor(role, extra=()):
    serial = "emulator-5554" if role == "host" else "emulator-5556"
    log = (output / f"{role}.log").open("w")
    files.append(log)
    process = subprocess.Popen([adb, "-s", serial, "shell", "am", "instrument", "-w", "-r",
        "-e", "class", f"{test}#{role}", "-e", "partyActor", role, *extra, component], stdout=log, stderr=subprocess.STDOUT)
    actors[role] = process


def pump(role, process):
    for line in process.stdout:
        events.put((role, line.strip()))


try:
    for port in (8987, 11473):
        subprocess.run([adb, "-s", "emulator-5554", "forward", f"tcp:{port}", f"tcp:{port}"], check=True)
    for role, serial in (("host", "emulator-5554"), ("guest", "emulator-5556")):
        subprocess.run([adb, "-s", serial, "logcat", "-c"], check=True)
        process = subprocess.Popen([adb, "-s", serial, "logcat", "-v", "raw", "-s", "WatchPartyPartyTest"], stdout=subprocess.PIPE, text=True)
        logcats.append(process)
        threading.Thread(target=pump, args=(role, process), daemon=True).start()
    actor("host")
    started = time.monotonic()
    while time.monotonic() - started < 540:
        try:
            role, line = events.get(timeout=1)
            print(f"[{role}] {line}", flush=True)
            match = re.search(r"PARTY_CODE=([A-Z0-9]{6})", line)
            if role == "host" and match and "guest" not in actors:
                actor("guest", ("-e", "roomCode", match[1], "-e", "hostAddress", "10.0.2.2"))
        except queue.Empty:
            pass
        if "guest" in actors and all(process.poll() is not None for process in actors.values()):
            break
        if actors["host"].poll() is not None and "guest" not in actors:
            break
    else:
        raise RuntimeError("Paired playback timed out; inspect actor logs")
    for log in files:
        log.flush()
    if set(actors) != {"host", "guest"}:
        raise RuntimeError("Host did not produce a room code")
    for role in actors:
        result = (output / f"{role}.log").read_text()
        if "OK (1 test)" not in result or "INSTRUMENTATION_STATUS_CODE: -3" in result:
            raise RuntimeError(f"{role} did not pass; inspect {output / (role + '.log')}")
    print("Both native playback actors passed.", flush=True)
finally:
    for role, process in actors.items():
        if process.poll() is None:
            process.terminate()
            serial = "emulator-5554" if role == "host" else "emulator-5556"
            subprocess.run([adb, "-s", serial, "shell", "am", "force-stop", "com.imluckii.watchparty.nativeapp"])
    for process in logcats:
        process.terminate()
    for log in files:
        log.close()
    for port in (8987, 11473):
        subprocess.run([adb, "-s", "emulator-5554", "forward", "--remove", f"tcp:{port}"], check=False)
