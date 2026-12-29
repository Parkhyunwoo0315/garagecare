"""Operator CLI for a trusted, local POSIX filesystem shared with the app."""
import argparse
import fcntl
import os
from pathlib import Path
import sys
import time


def write_state(directory, state):
    temporary = directory / "state.new"
    with temporary.open("w") as stream:
        stream.write(state + "\n")
        stream.flush()
        os.fsync(stream.fileno())
    temporary.replace(directory / "state")
    fd = os.open(directory, os.O_RDONLY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def drained(stream):
    try:
        fcntl.lockf(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
        return True
    except BlockingIOError:
        return False


def run(directory, action, timeout):
    if action == "init":
        directory.mkdir(mode=0o755)  # Refuse to reset any existing gate.
        (directory / "control.lock").touch(mode=0o600)
        (directory / "drain.lock").touch(mode=0o644)
        write_state(directory, "CLOSED")
        print("CLOSED / initialized")
        return 0
    with (directory / "control.lock").open("r+") as control:
        fcntl.flock(control, fcntl.LOCK_EX)
        state = (directory / "state").read_text().strip()
        if action == "close":
            write_state(directory, "CLOSED")
            state = "CLOSED"
        if state not in {"OPEN", "CLOSED"}:
            raise ValueError("Invalid state")
        if state == "OPEN":
            print("OPEN")
            return 0
        with (directory / "drain.lock").open("r+") as drain:
            deadline = time.monotonic() + timeout
            while not drained(drain):
                if action != "close" or time.monotonic() >= deadline:
                    print("CLOSED / DRAINING")
                    return 2
                time.sleep(0.05)
            if action == "open":
                write_state(directory, "OPEN")
                print("OPEN")
            else:
                print("CLOSED / DRAINED")
            return 0


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("action", choices=["init", "status", "close", "open"])
    parser.add_argument("--timeout", type=int, default=30)
    args = parser.parse_args()
    sys.exit(run(args.directory, args.action, args.timeout))
