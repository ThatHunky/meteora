#!/usr/bin/env python3
"""Receives Meteora's opt-in crash and usage reports. Standard library only.

    reports.py serve             PORT (8799) and DB (reports.db) come from the environment
    reports.py summary [days]    what came in, for people
    reports.py crashes [days]    crash groups as JSON, for scripts/reports.ps1
"""
import datetime
import json
import os
import re
import sqlite3
import sys
import threading
import time
from collections import Counter, defaultdict
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_BODY = 32 * 1024
PER_HOUR = 60  # from one address
PER_DAY = 5000  # in all
KEEP_DAYS = 180
MAX_DB = 200 * 1024 * 1024  # the oldest reports go first when it is full
CLEAN_EVERY = 3600  # seconds
KINDS = {"day", "crash", "anr", "native"}
ID = re.compile(r"[0-9a-f-]{36}")
DAY = re.compile(r"\d{4}-\d\d-\d\d")
KEY = re.compile(r"[a-z0-9_]{1,40}")
TEXT = {"app": 40, "build": 10, "model": 80, "lang": 20}


def clean(r):
    """The known fields of a report, or ValueError. Anything else in it is dropped, not stored.

    Printable text only: it is shown in a terminal, where control codes would act.
    """
    if not isinstance(r, dict) or r.get("v") != 1 or r.get("kind") not in KINDS:
        raise ValueError("kind")
    for field, form in (("id", ID), ("day", DAY)):
        if not isinstance(r.get(field), str) or not form.fullmatch(r[field]):
            raise ValueError(field)
    datetime.date.fromisoformat(r["day"])
    out = {k: r[k] for k in ("id", "kind", "day")}
    for field, most in TEXT.items():
        if not isinstance(r.get(field), str) or len(r[field]) > most or not r[field].isprintable():
            raise ValueError(field)
        out[field] = r[field]
    for field in ("code", "android"):
        if type(r.get(field)) is not int or not 0 <= r[field] < 10**9:
            raise ValueError(field)
        out[field] = r[field]
    if r["kind"] == "day":
        counts = r.get("counts")
        if not isinstance(counts, dict) or len(counts) > 200:
            raise ValueError("counts")
        for k, n in counts.items():
            if not KEY.fullmatch(k) or type(n) is not int or not 0 < n < 10**6:
                raise ValueError("counts")
        out["counts"] = counts
    else:
        trace = r.get("trace")
        if not isinstance(trace, list) or len(trace) > 400 or not all(isinstance(x, str) and len(x) <= 400 and x.isprintable() for x in trace):
            raise ValueError("trace")
        out["trace"] = trace
    return out


class Store:
    def __init__(self, path):
        self.lock = threading.Lock()
        self.db = sqlite3.connect(path, check_same_thread=False)
        self.db.execute("PRAGMA secure_delete = ON")  # Deleted reports are overwritten, not only unlinked.
        self.db.execute("CREATE TABLE IF NOT EXISTS reports(id TEXT PRIMARY KEY, received TEXT NOT NULL, kind TEXT NOT NULL, body TEXT NOT NULL)")
        self.db.execute("CREATE INDEX IF NOT EXISTS by_day ON reports(received)")
        self.db.commit()

    def add(self, report, today=None):
        """False when today's limit is reached. The same report twice is stored once."""
        today = today or datetime.date.today()
        with self.lock, self.db:
            self._trim(today)
            if self.db.execute("SELECT count(*) FROM reports WHERE received = ?", (today.isoformat(),)).fetchone()[0] >= PER_DAY:
                return False
            # The day only: the time of arrival would say more about a person than is needed.
            self.db.execute("INSERT OR IGNORE INTO reports VALUES(?,?,?,?)", (report["id"], today.isoformat(), report["kind"], json.dumps(report)))
            self._trim(today)
            return True

    def clean(self, today=None):
        """On a timer too: with no new reports the old ones would otherwise stay."""
        with self.lock, self.db:
            self._trim(today or datetime.date.today())

    def _trim(self, today):
        self.db.execute("DELETE FROM reports WHERE received < ?", ((today - datetime.timedelta(days=KEEP_DAYS)).isoformat(),))
        while self.size() > MAX_DB:
            if not self.db.execute("DELETE FROM reports WHERE rowid IN (SELECT rowid FROM reports ORDER BY received, rowid LIMIT 100)").rowcount:
                break

    def size(self):
        """Bytes in use. The file itself keeps freed pages and fills them again."""
        pages, free, each = (self.db.execute(f"PRAGMA {p}").fetchone()[0] for p in ("page_count", "freelist_count", "page_size"))
        return (pages - free) * each

    def since(self, days):
        first = (datetime.date.today() - datetime.timedelta(days=days)).isoformat()
        with self.lock:
            return [json.loads(b) for (b,) in self.db.execute("SELECT body FROM reports WHERE received >= ? ORDER BY received", (first,))]


class Limit:
    """Reports per address and hour. In memory only: addresses are never written down."""

    def __init__(self, most=PER_HOUR):
        self.most, self.hour, self.seen, self.lock = most, 0, Counter(), threading.Lock()

    def ok(self, address, now=None):
        hour = int((now or time.time()) // 3600)
        with self.lock:
            if hour != self.hour:
                self.hour, self.seen = hour, Counter()
            self.seen[address] += 1
            return self.seen[address] <= self.most


def keep_clean(store, stop):
    while True:
        try:
            store.clean()
        except sqlite3.Error as e:
            print("cleanup failed:", e, file=sys.stderr, flush=True)
        if stop.wait(CLEAN_EVERY):
            return


def handler(store, limit):
    class Handler(BaseHTTPRequestHandler):
        timeout = 15
        server_version, sys_version = "reports", ""

        def answer(self, code):
            self.send_response(code)
            self.send_header("Content-Length", "0")
            self.send_header("Connection", "close")
            self.end_headers()
            self.close_connection = True

        def do_POST(self):
            if self.path != "/v1/report":
                return self.answer(404)
            if not limit.ok(self.headers.get("X-Real-IP") or self.client_address[0]):
                return self.answer(429)
            size = self.headers.get("Content-Length", "")
            if not re.fullmatch("[0-9]+", size):  # isdigit() takes "²" too, and int() does not.
                return self.answer(411)
            if len(size) > 9 or int(size) > MAX_BODY:
                return self.answer(413)
            try:
                report = clean(json.loads(self.rfile.read(int(size))))
            except (ValueError, RecursionError):
                return self.answer(400)
            self.answer(204 if store.add(report) else 503)

        def do_GET(self):
            self.answer(204 if self.path == "/health" else 404)

        def log_message(self, *_):
            pass  # The default writes addresses.

    return Handler


def signature(trace):
    """The chain of types and the first lines of the innermost one: Android wraps many errors in one and the same outer type."""
    types = [i for i, line in enumerate(trace) if not line.startswith("at ")]
    return tuple(trace[i] for i in types), tuple(trace[types[-1]:][:5] if types else trace[:5])


def crash_groups(reports):
    """Same version, types and innermost lines = the same crash."""
    groups = defaultdict(list)
    for r in reports:
        if r["kind"] != "day":
            groups[(r["code"], r["build"], r["kind"], signature(r["trace"]))].append(r)
    out = []
    for (code, build, kind, _), rs in groups.items():
        out.append({
            "times": len(rs), "kind": kind, "app": rs[0]["app"], "code": code, "build": build, "last": max(r["day"] for r in rs),
            "android": sorted({r["android"] for r in rs}), "models": sorted({r["model"] for r in rs}), "trace": rs[-1]["trace"],
        })
    return sorted(out, key=lambda g: -g["times"])


def summary(reports, days):
    use = [r for r in reports if r["kind"] == "day"]
    lines = [f"Last {days} days: {len(use)} daily reports, {len(reports) - len(use)} crash reports"]

    def table(title, counts, most=15):
        if counts:
            lines.extend(["", title] + [f"  {n:>7}  {k}" for k, n in counts.most_common(most)])

    per_day = Counter(r["day"] for r in use)
    if per_day:
        lines += ["", "People a day (those who opted in)"] + [f"  {n:>7}  {d}" for d, n in sorted(per_day.items())[-14:]]
    # Reports, not people: one phone sends one a day.
    table("Version", Counter(f'{r["app"]} {r["build"]}' for r in use))
    table("Android API", Counter(r["android"] for r in use))
    table("Model", Counter(r["model"] for r in use))
    table("Language", Counter(r["lang"] for r in use))
    totals = Counter()
    for r in use:
        totals.update(r["counts"])
    table("Counters", totals, 200)
    return "\n".join(lines)


def main(args):
    what = args[0] if args else "serve"
    store = Store(os.environ.get("DB", "reports.db"))
    days = int(args[1]) if len(args) > 1 else 30
    if what == "serve":
        threading.Thread(target=keep_clean, args=(store, threading.Event()), daemon=True).start()
        ThreadingHTTPServer(("127.0.0.1", int(os.environ.get("PORT", "8799"))), handler(store, Limit())).serve_forever()
    elif what == "summary":
        print(summary(store.since(days), days))
    elif what == "crashes":
        print(json.dumps(crash_groups(store.since(days))))
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
