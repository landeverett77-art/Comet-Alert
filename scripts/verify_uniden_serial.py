#!/usr/bin/env python3
"""Verify Uniden SDS identity and status envelopes over serial or UDP.

Install serial support with: python -m pip install pyserial
Serial: python scripts/verify_uniden_serial.py --serial /dev/ttyACM0
UDP:    python scripts/verify_uniden_serial.py --udp-host 192.0.2.10
"""
import argparse
import socket
import sys
import time
import xml.etree.ElementTree as ET


def parse_sds_envelope(raw: bytes, expected_cmd: str) -> str:
    """Validate an SDS command response and return its value/XML body."""
    try:
        text = raw.decode("ascii", errors="strict").strip("\x00\r\n ")
    except UnicodeDecodeError as exc:
        raise ValueError(f"{expected_cmd} response is not ASCII") from exc
    prefix = f"{expected_cmd},"
    if not text.startswith(prefix):
        raise ValueError(
            f"Missing {prefix!r} envelope in {expected_cmd} response: {text[:80]!r}"
        )
    body = text[len(prefix):].strip()
    if not body:
        raise ValueError(f"Empty {expected_cmd} response body")
    if expected_cmd in {"MDL", "VER"}:
        return body
    try:
        ET.fromstring(body)
    except ET.ParseError as exc:
        raise ValueError(f"Malformed XML in {expected_cmd} response: {exc}") from exc
    return body


def query_serial(port: str, baud: int, cmd: str, settle: float) -> bytes:
    try:
        import serial
    except ImportError as exc:
        raise RuntimeError(
            "Serial mode requires pyserial: python -m pip install pyserial"
        ) from exc

    with serial.Serial(port, baud, timeout=1.0, write_timeout=1.0) as ser:
        ser.reset_input_buffer()
        ser.write(f"{cmd}\r".encode("ascii"))
        ser.flush()
        time.sleep(settle)
        return ser.read_all()


def query_udp(host: str, port: int, cmd: str, timeout: float) -> bytes:
    """Collect UDP response datagrams until a CR terminator or timeout."""
    chunks = []
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.settimeout(timeout)
        sock.sendto(f"{cmd}\r".encode("ascii"), (host, port))
        while True:
            try:
                data, _peer = sock.recvfrom(4096)
                chunks.append(data)
                if b"\r" in data or data.endswith(b"\n"):
                    break
            except socket.timeout:
                break
    return b"".join(chunks)


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Verify Uniden SDS serial/UDP response envelopes and XML status."
    )
    transport = parser.add_mutually_exclusive_group(required=True)
    transport.add_argument("--serial", help="Serial port, e.g. /dev/ttyACM0 or COM3")
    transport.add_argument("--udp-host", help="SDS200 IP address for UDP verification")
    parser.add_argument("--baud", type=int, default=115200)
    parser.add_argument("--udp-port", type=int, default=50536)
    parser.add_argument("--settle", type=float, default=0.25,
                        help="Serial response settle time in seconds")
    parser.add_argument("--timeout", type=float, default=1.0,
                        help="UDP receive timeout in seconds")
    args = parser.parse_args()

    if args.baud <= 0 or not 1 <= args.udp_port <= 65535:
        parser.error("baud must be positive and UDP port must be 1..65535")
    if args.settle < 0 or args.timeout <= 0:
        parser.error("settle cannot be negative and timeout must be positive")

    def send(command: str) -> bytes:
        if args.serial:
            return query_serial(args.serial, args.baud, command, args.settle)
        return query_udp(args.udp_host, args.udp_port, command, args.timeout)

    try:
        model = parse_sds_envelope(send("MDL"), "MDL")
        version = parse_sds_envelope(send("VER"), "VER")
        print(f"Model: {model} | Firmware: {version}")

        for command in ("GSI", "PSI"):
            xml_payload = parse_sds_envelope(send(command), command)
            root = ET.fromstring(xml_payload)
            screen = root.attrib.get("V_Screen", "unknown")
            print(
                f"{command}: valid XML ({len(xml_payload)} bytes), "
                f"V_Screen={screen!r}"
            )
    except (OSError, RuntimeError, ValueError, socket.timeout) as exc:
        print(f"Uniden verification failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
