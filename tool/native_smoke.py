"""Run three isolated native Flutter processes; print sanitized validation receipts."""
import argparse
import json
import queue
import shutil
import subprocess
import sys
import threading
import time
from pathlib import Path


def run_step(device, pin, expected_step):
    flutter = shutil.which('flutter')
    if not flutter:
        raise RuntimeError('Flutter must be available on PATH.')
    args = [flutter, 'run', '--debug', '--no-pub', '-d', device,
            '-t', 'tool/validate_native_platform.dart']
    if pin:
        args.append(f'--dart-define=VALIDATION_PIN={pin}')
    process = subprocess.Popen(args, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                               stderr=subprocess.STDOUT, text=True, bufsize=1)
    lines = queue.Queue()

    def read_lines():
        for line in process.stdout:
            lines.put(line)
        lines.put(None)

    threading.Thread(target=read_lines, daemon=True).start()
    deadline = time.monotonic() + 900
    receipt = None
    last_lines = []
    try:
        while time.monotonic() < deadline:
            try:
                line = lines.get(timeout=1)
            except queue.Empty:
                continue
            if line is None:
                break
            last_lines = (last_lines + [line.rstrip()])[-20:]
            if 'PROXMIE_NATIVE_VALIDATION ' in line:
                receipt = json.loads(line.split('PROXMIE_NATIVE_VALIDATION ', 1)[1])
                break
        if receipt is None:
            raise RuntimeError('Native validation did not produce a receipt.\n' + '\n'.join(last_lines))
        print(json.dumps(receipt), flush=True)
        if receipt.get('step') != expected_step or receipt.get('passed') is not True:
            raise RuntimeError('Native validation failed; preserve isolated records and review the native store/fixture.')
        return receipt
    finally:
        if process.poll() is None:
            try:
                process.stdin.write('q\n')
                process.stdin.flush()
                process.wait(timeout=20)
            except (OSError, subprocess.TimeoutExpired):
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--device', required=True, help='flutter devices ID: linux, windows, macos, phone or simulator ID')
    parser.add_argument('--start-step', type=int, choices=[1, 2, 3], default=1,
                        help='Resume a preserved, already-started validation sequence')
    parser.add_argument('--pin', default='', help='public SHA-256 printed by the loopback TLS fixture')
    args = parser.parse_args()
    if args.pin and (len(args.pin) != 64 or any(c not in '0123456789abcdef' for c in args.pin)):
        parser.error('--pin must be a lowercase SHA-256')
    root = Path(__file__).resolve().parent.parent
    if Path.cwd().resolve() != root:
        parser.error('Run from the Proxmie repository root.')
    for step in range(args.start_step, 4):
        print(f'Launching independent native validation process {step}/3…', flush=True)
        run_step(args.device, args.pin, step)
    print('PASS: three independent processes, verified native restore and removal.', flush=True)


if __name__ == '__main__':
    try:
        main()
    except (RuntimeError, OSError) as error:
        print(str(error), file=sys.stderr)
        sys.exit(1)
