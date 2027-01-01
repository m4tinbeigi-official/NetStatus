import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))
import netstatus as nabz  # noqa: E402


def entries(ok_count, total=4):
    return {str(i): {"ok": i < ok_count, "ms": 10} for i in range(total)}


def scenario(domestic, open_f, filtered, dns_direct, tools=0):
    return {
        "https": {"domestic": entries(domestic, 2), "open": entries(open_f),
                  "filtered": entries(filtered), "tools": entries(tools)},
        "dns_system": {"domestic": entries(domestic, 2)},
        "dns_direct": {"resolvers": {k: {**v, "txt_ok": v["ok"]}
                                     for k, v in entries(dns_direct).items()},
                       "hijack": None},
        "doh_dot": {"doh": entries(0, 2), "dot": entries(0, 3)},
        "sni": {"cloudflare-dns.com": {"ok": True, "ms": 5},
                "_verdict": {"sni_filtering_suspected": False, "blocked_sni": []}},
        "ports": {"1.1.1.1:443": {"ok": open_f > 0, "ms": 5},
                  "149.154.167.51:443": {"ok": False, "ms": 5}},
        "misc": {"cloudflare_trace": {"ok": open_f > 0, "loc": "IR", "warp": "off"},
                 "ipv6_connect": {"ok": False},
                 "latency": {"median_ms": 50, "jitter_ms": 5, "loss": "0/5"}},
    }


class ClassifyTest(unittest.TestCase):
    def test_intranet_only(self):
        v = nabz.classify(scenario(2, 0, 0, 0))
        self.assertEqual(v["rung"], 1)

    def test_dns_only(self):
        v = nabz.classify(scenario(2, 0, 0, 4))
        self.assertEqual(v["rung"], 2)
        tunnel = [m for m in v["methods"] if "تونل DNS" in m["method"]][0]
        self.assertEqual(tunnel["level"], 3)

    def test_normal_filtering(self):
        v = nabz.classify(scenario(2, 4, 0, 4, tools=4))
        self.assertEqual(v["rung"], 4)

    def test_open(self):
        v = nabz.classify(scenario(2, 4, 4, 4, tools=4))
        self.assertEqual(v["rung"], 5)
        self.assertGreater(v["score"], 80)

    def test_total_blackout(self):
        v = nabz.classify(scenario(0, 0, 0, 0))
        self.assertEqual(v["rung"], 0)


class FaDigitsTest(unittest.TestCase):
    def test_digits(self):
        self.assertEqual(nabz.fa_digits(5), "۵")
        self.assertEqual(nabz.fa_digits(94), "۹۴")
        self.assertEqual(nabz.fa_digits("0/5"), "۰/۵")

    def test_report_headline_is_all_persian_digits(self):
        checks = scenario(2, 4, 3, 4, tools=4)
        verdict = nabz.classify(checks)
        report = nabz.report_fa(checks, verdict)
        self.assertIn("پله‌ی شبکه: ۵ از ۵", report)
        self.assertRegex(report, r"امتیاز اتصال: [۰-۹]+ از ۱۰۰")
        self.assertNotRegex(report, r"پله‌ی شبکه: [0-9]")
        self.assertNotRegex(report, r"امتیاز اتصال: [0-9]")


if __name__ == "__main__":
    unittest.main()
