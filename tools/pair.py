#!/usr/bin/env python3
"""Pair via an already authorised ADB connection, without secrets in arguments."""

import argparse
import getpass
import json
import socket
import subprocess


def pair(serial, code, server, user, secret):
    if not (code.isascii() and code.isdigit() and len(code) == 8):
        raise SystemExit("Enter the eight digits shown on the TV.")
    payload = (
        json.dumps({"server": server, "user": user, "secret": secret}).encode() + b"\n"
    )
    if len(payload) >= 8192:
        raise SystemExit("Sign-in details too long.")
    adb = ["adb"] + (["-s", serial] if serial else [])
    port = subprocess.check_output(
        adb + ["forward", "tcp:0", "localabstract:ha-google-tv-" + code], text=True
    ).strip()
    try:
        with socket.create_connection(("127.0.0.1", int(port)), timeout=5) as conn:
            conn.sendall(payload)
            conn.shutdown(socket.SHUT_WR)
            conn.recv(1)
    finally:
        subprocess.run(adb + ["forward", "--remove", "tcp:" + port], check=True)
    print("Check the TV for the sign-in result.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("-s", "--serial", help="ADB device if multiple are connected")
    options = parser.parse_args()
    code = input("TV pairing code > ").replace(" ", "")
    server = input("Home Assistant URL > ").strip()
    if server.startswith("http:"):
        print("HTTP is unencrypted. Use only on a trusted network.")
    user = input("Username (blank for token) > ").strip()
    secret = getpass.getpass("Password or long-lived token > ")
    pair(options.serial, code, server, user, secret)
