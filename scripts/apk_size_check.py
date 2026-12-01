#!/usr/bin/env python3
"""APK size budget gate (ADR-010, Phase 8 of docs/IMPLEMENTATION_PLAN.md).

Checks one APK against the budget recorded in config/apk-size-budget.txt. The
budget there is the size of the universal debug APK at the commit named by
baseline_sha plus 2 MiB of headroom, rounded up to the next 100 KB; the
universal APK is the gate's subject because the app's ABI splits make every
other APK a strict subset of it.

Usage:
    python3 scripts/apk_size_check.py app/build/outputs/apk/debug/app-universal-debug.apk
    python3 scripts/apk_size_check.py --self-test

Exit codes: 0 under budget, 1 over budget or a failed self-test, 2 the APK (or
budget file) could not be read.
"""

import argparse
import os
import sys
import tempfile

DEFAULT_BUDGET_FILE = os.path.join(
    os.path.dirname(os.path.abspath(__file__)), os.pardir, "config", "apk-size-budget.txt"
)

# ADR-010: the gate fails if the APK exceeds main + 2 MiB.
HEADROOM_BYTES = 2 * 1024 * 1024
# Rounding the budget up to whole 100 KB steps keeps the recorded number stable
# against byte-level churn (zip timestamps and such) between measurements.
ROUND_UP_BYTES = 100 * 1024
BYTES_PER_MIB = 1024.0 * 1024.0


def parse_budget(path):
    """Read the budget file and return (budget_bytes, baseline_sha, measured_bytes).

    The format is one header comment line followed by three key=value lines;
    blank lines and #-comments are skipped so future annotation does not break
    the parser.
    """
    budget = None
    sha = None
    measured = None
    with open(path, "r", encoding="utf-8") as handle:
        for line in handle:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            key, sep, value = line.partition("=")
            if not sep:
                raise ValueError("budget file %s: malformed line %r" % (path, line))
            key = key.strip()
            value = value.strip()
            if key == "budget_bytes":
                budget = int(value)
            elif key == "measured_bytes":
                measured = int(value)
            elif key == "baseline_sha":
                sha = value
    if budget is None:
        raise ValueError("budget file %s: budget_bytes missing" % path)
    return budget, sha, measured


def expected_budget(measured_bytes):
    """The budget for a given measurement: measured + 2 MiB, rounded up."""
    total = measured_bytes + HEADROOM_BYTES
    return ((total + ROUND_UP_BYTES - 1) // ROUND_UP_BYTES) * ROUND_UP_BYTES


def check_apk(apk_path, budget_bytes):
    """Compare one APK's size to the budget; True means under or equal."""
    return os.path.getsize(apk_path) <= budget_bytes


def report(apk_path, ok, measured_bytes, budget_bytes, sha, measured_at):
    """Print the verdict; returns the process exit code for the outcome."""
    verdict = "PASS" if ok else "FAIL"
    print("%s: %s" % (verdict, apk_path))
    print("  measured : %d bytes (%.2f MiB)" % (measured_bytes, measured_bytes / BYTES_PER_MIB))
    print("  budget   : %d bytes (%.2f MiB)" % (budget_bytes, budget_bytes / BYTES_PER_MIB))
    if sha:
        print("  baseline : %s at %d bytes" % (sha, measured_at))
    if ok:
        print("  headroom : %d bytes" % (budget_bytes - measured_bytes))
        return 0
    print(
        "  over budget by %d bytes. See ADR-010: a regression blocks the merge; "
        "a deliberate increase is a separate PR that updates the budget file "
        "with the reason stated in the commit message." % (measured_bytes - budget_bytes),
        file=sys.stderr,
    )
    return 1


def self_test():
    """Verify the script's own paths without needing a real APK.

    Builds a synthetic budget file, exercises the parser and the budget
    arithmetic, then checks two fake "APKs" — one under and one over the
    budget — and asserts each verdict is what it should be.
    """
    failures = []

    def expect(condition, label):
        if condition:
            print("PASS: %s" % label)
        else:
            failures.append(label)
            print("FAIL: %s" % label)

    with tempfile.TemporaryDirectory() as tmp:
        budget_file = os.path.join(tmp, "apk-size-budget.txt")
        with open(budget_file, "w", encoding="utf-8") as handle:
            handle.write("# header comment the parser must skip\n")
            handle.write("budget_bytes=1000\n")
            handle.write("baseline_sha=deadbeefcafe\n")
            handle.write("measured_bytes=800\n")

        budget, sha, measured_at = parse_budget(budget_file)
        expect(budget == 1000, "parse: budget_bytes read")
        expect(sha == "deadbeefcafe", "parse: baseline_sha read")
        expect(measured_at == 800, "parse: measured_bytes read")

        # 800 + 2 MiB = 2,097,952; the next 100 KB multiple up is 2,150,400.
        expect(expected_budget(800) == 2150400, "arithmetic: headroom + round up")
        # 53248 + 2 MiB is already an exact 100 KB multiple (2,150,400): the
        # round-up must leave it there, not push it one step further.
        expect(expected_budget(53248) == 21 * ROUND_UP_BYTES, "arithmetic: exact boundary stays put")

        under = os.path.join(tmp, "under.apk")
        over = os.path.join(tmp, "over.apk")
        with open(under, "wb") as handle:
            handle.truncate(999)
        with open(over, "wb") as handle:
            handle.truncate(1001)

        expect(check_apk(under, budget), "check: apk under budget passes")
        expect(not check_apk(over, budget), "check: apk over budget fails")

        broken = os.path.join(tmp, "broken.txt")
        with open(broken, "w", encoding="utf-8") as handle:
            handle.write("budget=1000\n")
        try:
            parse_budget(broken)
            expect(False, "parse: missing budget_bytes rejected")
        except ValueError:
            expect(True, "parse: missing budget_bytes rejected")

    return 1 if failures else 0


def main(argv):
    parser = argparse.ArgumentParser(description="Check an APK against the ADR-010 size budget.")
    parser.add_argument("apk", nargs="?", help="path to the universal debug APK")
    parser.add_argument(
        "--budget-file",
        default=DEFAULT_BUDGET_FILE,
        help="budget file to check against (default: config/apk-size-budget.txt)",
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="verify the script itself with synthetic files and exit",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()

    if not args.apk:
        parser.error("an APK path is required unless --self-test is given")
    if not os.path.isfile(args.apk):
        print("FAIL: no such APK: %s" % args.apk, file=sys.stderr)
        return 2

    try:
        budget_bytes, sha, measured_at = parse_budget(args.budget_file)
    except (OSError, ValueError) as error:
        print("FAIL: cannot read the budget: %s" % error, file=sys.stderr)
        return 2

    ok = check_apk(args.apk, budget_bytes)
    return report(args.apk, ok, os.path.getsize(args.apk), budget_bytes, sha, measured_at)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
