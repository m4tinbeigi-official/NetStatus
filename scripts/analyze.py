#!/usr/bin/env python3
"""Aggregate NetStatus JSON reports for analysis.

Usage:
  python3 scripts/analyze.py data/reports/*.json
  python3 scripts/analyze.py --issues issues.json   # gh issue list --json body export

Prints a markdown summary: rung distribution, average score, per-method
odds, and breakdown by operator/city when present. No IPs are expected in
reports; any found are ignored.
"""
import argparse
import collections
import glob
import json
import re
import statistics
import sys

_FA_DIGITS = str.maketrans("0123456789.", "۰۱۲۳۴۵۶۷۸۹٫")


def fa_digits(value):
    """Persian digits for numbers shown in Persian text."""
    return str(value).translate(_FA_DIGITS)


def load_reports(paths):
    reports = []
    for path in paths:
        for name in glob.glob(path):
            try:
                with open(name, encoding="utf-8") as fh:
                    data = json.load(fh)
                if isinstance(data, list):
                    reports.extend(data)
                else:
                    reports.append(data)
            except Exception as exc:  # noqa: BLE001
                print("skip %s: %s" % (name, exc), file=sys.stderr)
    return [r for r in reports if isinstance(r, dict) and "verdict" in r]


def load_issues(path):
    with open(path, encoding="utf-8") as fh:
        issues = json.load(fh)
    reports = []
    for issue in issues:
        body = issue.get("body") or ""
        for block in re.findall(r"```json\s*(.*?)```", body, re.S):
            try:
                data = json.loads(block)
            except Exception:  # noqa: BLE001
                continue
            if isinstance(data, dict) and "verdict" in data:
                reports.append(data)
    return reports


def summarize(reports):
    if not reports:
        return "هیچ گزارش معتبری پیدا نشد."
    rungs = collections.Counter(r["verdict"]["rung"] for r in reports)
    scores = [r["verdict"]["score"] for r in reports]
    methods = collections.defaultdict(list)
    for r in reports:
        for m in r["verdict"].get("methods", []):
            methods[m["method"]].append(m["level"])
    lines = ["# تحلیل گزارش‌های NetStatus", "",
             "تعداد گزارش: %s" % fa_digits(len(reports)),
             "میانگین امتیاز اتصال: %s از ۱۰۰" % fa_digits("%.1f" % statistics.mean(scores)), "",
             "## پله‌ی شبکه", ""]
    titles = {0: "خاموشی کامل", 1: "فقط اینترنت ملی", 2: "فقط DNS",
              3: "فیلترینگ سنگین", 4: "فیلترینگ معمولی", 5: "باز"}
    for rung in sorted(rungs):
        lines.append("- پله‌ی %s (%s): %s گزارش (%s٪)" % (
            fa_digits(rung), titles.get(rung, "?"), fa_digits(rungs[rung]),
            fa_digits("%.0f" % (100 * rungs[rung] / len(reports)))))
    lines += ["", "## شانس هر راه (میانگین سطح ۰ تا ۳)", ""]
    for name, levels in sorted(methods.items(),
                               key=lambda kv: -statistics.mean(kv[1])):
        lines.append("- %s: %s از ۳ (%s گزارش)" % (
            name, fa_digits("%.2f" % statistics.mean(levels)),
            fa_digits(len(levels))))
    for field, label in (("operator", "اپراتور"), ("city", "شهر")):
        groups = collections.defaultdict(list)
        for r in reports:
            if r.get(field):
                groups[r[field]].append(r["verdict"]["score"])
        if groups:
            lines += ["", "## بر اساس %s" % label, ""]
            for name, vals in sorted(groups.items()):
                lines.append("- %s: %s گزارش، میانگین امتیاز %s" % (
                    name, fa_digits(len(vals)),
                    fa_digits("%.1f" % statistics.mean(vals))))
    return "\n".join(lines)


def main():
    ap = argparse.ArgumentParser(description="تحلیل گزارش‌های NetStatus")
    ap.add_argument("paths", nargs="*", help="فایل‌های JSON گزارش")
    ap.add_argument("--issues", help="خروجی JSON ایشوهای گیت‌هاب")
    args = ap.parse_args()
    reports = load_reports(args.paths or ["data/reports/*.json"])
    if args.issues:
        reports += load_issues(args.issues)
    print(summarize(reports))
    return 0


if __name__ == "__main__":
    sys.exit(main())
