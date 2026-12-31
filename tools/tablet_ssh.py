#!/usr/bin/env python3
"""Run a command on a tablet using TABLET_IP, TABLET_USER and TABLET_PASS."""
import sys
import os
import warnings
import paramiko

warnings.filterwarnings("ignore")

for setting in ("TABLET_IP", "TABLET_USER", "TABLET_PASS"):
    if not os.environ.get(setting):
        sys.exit(f"Set {setting} before using the tablet SSH helper.")

TABLET_IP = os.environ["TABLET_IP"]
TABLET_PORT = int(os.environ.get("TABLET_PORT", "8022"))
TABLET_USER = os.environ["TABLET_USER"]
TABLET_PASS = os.environ["TABLET_PASS"]

def run(cmd, timeout=30):
    client = paramiko.SSHClient()
    client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    client.connect(TABLET_IP, port=TABLET_PORT, username=TABLET_USER, password=TABLET_PASS, timeout=10)
    stdin, stdout, stderr = client.exec_command(cmd, timeout=timeout)
    out = stdout.read().decode()
    err = stderr.read().decode()
    client.close()
    if out:
        print(out, end='')
    if err:
        print(err, end='', file=sys.stderr)

if __name__ == '__main__':
    run(' '.join(sys.argv[1:]))
