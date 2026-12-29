#!/usr/bin/env python3
"""Read-only Uniden serial smoke test for MDL, VER, GSI and PSI commands.

Install: python -m pip install pyserial
Run:     python scripts/verify_uniden_serial.py --port /dev/ttyACM0
"""
import argparse
import os
import sys
import time

try:
    import serial
except ImportError:
    print("Missing dependency: install pyserial with 'python -m pip install pyserial'", file=sys.stderr)
    raise SystemExit(2)

COMMANDS = ("MDL", "VER", "GSI", "PSI")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--port",
        default=os.environ.get("SDR_SERIAL_PORT", "/dev/ttyACM0"),
        help="Serial port (default: SDR_SERIAL_PORT or /dev/ttyACM0)",
    )
    parser.add_argument("--baud", type=int, default=115200)
    parser.add_argument("--settle", type=float, default=0.25,
                        help="Seconds to wait for each scanner response")
    args = parser.parse_args()
    if args.baud <= 0 or args.settle < 0:
        parser.error("--baud must be positive and --settle cannot be negative")

    try:
        with serial.Serial(args.port, args.baud, timeout=1.0, write_timeout=1.0) as ser:
            for command in COMMANDS:
                ser.reset_input_buffer()
                ser.write((command + "\r").encode("ascii"))
                ser.flush()
                time.sleep(args.settle)
                raw = ser.read_all().decode("ascii", errors="replace")
                print(f"=== {command} ===")
                print(raw if raw else "[no response]")
                print()
    except serial.SerialException as exc:
        print(f"Serial verification failed on {args.port}: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
