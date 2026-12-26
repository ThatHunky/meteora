import datetime
import http.client
import json
import threading
import time
import unittest
import uuid
from http.server import ThreadingHTTPServer

import reports as r


def day(**more):
    return {"v": 1, "id": str(uuid.uuid4()), "kind": "day", "day": "2026-12-26", "app": "0.1.0", "code": 4, "build": "release",
            "android": 36, "model": "Maker One", "lang": "uk", "counts": {"opened": 3}} | more


def crash(**more):
    c = day(**({"kind": "crash", "trace": ["java.lang.IllegalStateException", "at a.b.C.d(E.kt:1)"]} | more))
    del c["counts"]
    return c


class Clean(unittest.TestCase):
    def test_unknown_fields_are_dropped(self):
        self.assertNotIn("song", r.clean(day(song="A title")))

    def test_bad_reports_are_refused(self):
        for bad in ([], day(v=2), day(kind="x"), day(id="1"), day(day="2026-13-01"), day(app="x" * 41), day(code=True), day(android="36"),
                    day(counts={"A title": 1}), day(counts={"opened": "3"}), day(counts={"opened": -1}), crash(trace="text"), crash(trace=["x" * 401]),
                    day(model="A\x1b[2J"), crash(trace=["at a\x1b]0;x"]), crash(trace=["a\nb"])):
            with self.assertRaises(ValueError, msg=str(bad)[:80]):
                r.clean(bad)


class Stored(unittest.TestCase):
    def setUp(self):
        self.store = r.Store(":memory:")

    def test_a_report_sent_twice_counts_once(self):
        one = r.clean(day())
        self.store.add(one)
        self.store.add(one)
        self.assertEqual(1, len(self.store.since(1)))

    def test_old_reports_go(self):
        today = datetime.date.today()
        self.store.add(r.clean(day()), today - datetime.timedelta(days=r.KEEP_DAYS + 1))
        self.store.add(r.clean(day()), today)
        self.assertEqual(1, len(self.store.since(9999)))

    def test_old_reports_go_with_no_new_ones(self):
        today = datetime.date.today()
        self.store.add(r.clean(day()), today - datetime.timedelta(days=r.KEEP_DAYS + 1))
        self.store.add(r.clean(day()), today - datetime.timedelta(days=r.KEEP_DAYS))
        r.CLEAN_EVERY, was = 0.01, r.CLEAN_EVERY
        stop = threading.Event()
        worker = threading.Thread(target=r.keep_clean, args=(self.store, stop))
        worker.start()
        try:
            for _ in range(200):
                if len(self.store.since(9999)) == 1:
                    break
                time.sleep(0.01)
            self.assertEqual(1, len(self.store.since(9999)))
            self.assertTrue(worker.is_alive())
        finally:
            stop.set()
            worker.join()
            r.CLEAN_EVERY = was

    def test_a_full_database_drops_the_oldest(self):
        r.MAX_DB, was = 2 * 1024 * 1024, r.MAX_DB
        try:
            today = datetime.date.today()
            trace = ["at " + "x" * 390] * 60
            for i in range(200):
                self.assertTrue(self.store.add(r.clean(crash(trace=trace, day=str(today - datetime.timedelta(days=199 - i)))), today - datetime.timedelta(days=(199 - i) // 2)))
            self.assertLessEqual(self.store.size(), r.MAX_DB)
            left = self.store.since(9999)
            self.assertGreater(len(left), 20)
            self.assertLess(len(left), 200)
            self.assertEqual(str(today), left[-1]["day"])
        finally:
            r.MAX_DB = was

    def test_the_day_is_capped(self):
        r.PER_DAY, was = 2, r.PER_DAY
        try:
            self.assertEqual([True, True, False], [self.store.add(r.clean(day())) for _ in range(3)])
        finally:
            r.PER_DAY = was

    def test_summary_and_groups(self):
        all_ = [r.clean(x) for x in (day(), day(counts={"opened": 2}), crash(), crash())]
        self.assertRegex(r.summary(all_, 30), r"2 daily reports, 2 crash reports[\s\S]*5  opened")
        self.assertEqual([2], [g["times"] for g in r.crash_groups(all_)])

    def test_the_inner_cause_tells_crashes_apart(self):
        outer = ["java.lang.RuntimeException"] + [f"at android.X.a(X.java:{i})" for i in range(9)]
        a, b = (crash(trace=outer + ["Caused by: java.lang.IllegalStateException", f"at app.{x}(Y.kt:1)"]) for x in "ab")
        self.assertEqual([2, 1], [g["times"] for g in r.crash_groups([r.clean(x) for x in (a, b, a | {"id": str(uuid.uuid4())})])])


class Http(unittest.TestCase):
    def setUp(self):
        self.store = r.Store(":memory:")
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), r.handler(self.store, r.Limit(4)))
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def post(self, body, path="/v1/report", size=None):
        c = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=5)
        c.request("POST", path, body, {"X-Real-IP": "203.0.113.5"} | ({"Content-Length": size} if size else {}))
        return c.getresponse().status

    def test_answers(self):
        self.assertEqual(404, self.post("{}", "/other"))
        self.assertEqual(204, self.post(json.dumps(day())))
        self.assertEqual(400, self.post("not json"))
        self.assertEqual(413, self.post("x" * (r.MAX_BODY + 1)))
        self.assertEqual(400, self.post("[" * 30000))
        self.assertEqual(429, self.post(json.dumps(day())))
        self.assertEqual(1, len(self.store.since(1)))

    def test_a_length_that_is_no_number(self):
        self.assertEqual(411, self.post("{}", size="\xb2"))


if __name__ == "__main__":
    unittest.main()
