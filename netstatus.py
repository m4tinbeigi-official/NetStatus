#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
نبض شبکه (Nabz) — بررسی وضعیت اینترنت و راه‌های دور زدن فیلترینگ ایران

روی اینترنت فعلی اجرا می‌شود و می‌گوید:
  * شبکه الان روی کدام پله است: باز، فیلترینگ معمولی، فقط سرویس‌های بزرگ،
    فقط DNS، فقط اینترنت ملی، یا خاموشی کامل
  * هر راه دور زدن (مستقیم، DoH/DoT، WARP، تور، سایفون، سرور شخصی Reality،
    کلودفلر، تونل DNS، پروکسی تلگرام، پیام آفلاین) چقدر شانس دارد و چرا

بدون هیچ وابستگی؛ فقط پایتون ۳٫۸ به بالا.
ویندوز، مک، لینوکس و اندروید (Termux).

    python3 nabz.py                 گزارش فارسی
    python3 nabz.py --json          خروجی JSON
    python3 nabz.py --html r.html   گزارش HTML
    python3 nabz.py --quick         سریع‌تر، تست کمتر
    python3 nabz.py --server host:443 --tunnel-domain t.example.com
                                    سرور و دامنه‌ی تونل خودتان را هم تست می‌کند

حریم خصوصی: ابزار فقط به مقصدهایی که در گزارش می‌بینید درخواست می‌فرستد
(سایت‌های معروف، رزولورهای عمومی، سرورهای تلگرام). هیچ داده‌ای جمع یا
ارسال نمی‌شود. برای نتیجه‌ی درست، فیلترشکن را خاموش کنید.
"""

import argparse
import concurrent.futures
import html
import os
import json
import platform
import random
import socket
import ssl
import statistics
import struct
import sys
import time
import urllib.error
import urllib.request

VERSION = "1.0.3"
UA = "nabz-netcheck/" + VERSION

DOMESTIC = ["aparat.com", "digikala.com", "divar.ir"]
OPEN_FOREIGN = ["wikipedia.org", "github.com", "cloudflare.com", "google.com"]
FILTERED = ["youtube.com", "x.com", "instagram.com", "telegram.org", "facebook.com"]
RESOLVERS = ["1.1.1.1", "8.8.8.8", "9.9.9.9", "208.67.222.222"]
TELEGRAM_DCS = ["149.154.167.51", "91.108.56.100", "91.108.4.100"]


# ---------------------------------------------------------------- helpers

_FA_DIGITS = str.maketrans("0123456789", "۰۱۲۳۴۵۶۷۸۹")


def fa_digits(value):
    """Persian digits for numbers shown in Persian text; JSON stays numeric."""
    return str(value).translate(_FA_DIGITS)


def timed(fn):
    start = time.monotonic()
    try:
        result = fn()
        return True, result, round((time.monotonic() - start) * 1000)
    except Exception as exc:  # noqa: BLE001 - report, don't crash
        return False, f"{type(exc).__name__}: {exc}", round((time.monotonic() - start) * 1000)


def tcp_connect(host, port, timeout):
    with socket.create_connection((host, port), timeout=timeout):
        return True


def tls_handshake(host, port, sni, timeout):
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    with socket.create_connection((host, port), timeout=timeout) as sock:
        with ctx.wrap_socket(sock, server_hostname=sni) as tls:
            return tls.version()


def http_probe(url, timeout, read=8192):
    req = urllib.request.Request(url, headers={"User-Agent": UA}, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = resp.read(read)
            return {"status": resp.status, "final_url": resp.geturl(),
                    "bytes": len(body), "body_head": body[:512].decode("utf-8", "ignore")}
    except urllib.error.HTTPError as exc:
        body = exc.read(read) if hasattr(exc, "read") else b""
        return {"status": exc.code, "final_url": exc.geturl() if hasattr(exc, "geturl") else url,
                "bytes": len(body), "body_head": body[:512].decode("utf-8", "ignore")}


# ---------------------------------------------------------------- DNS wire

def dns_query_packet(name, qtype=1, rd=True):
    tid = random.randint(0, 65535)
    flags = 0x0100 if rd else 0x0000
    header = struct.pack(">HHHHHH", tid, flags, 1, 0, 0, 0)
    qname = b"".join(struct.pack("B", len(p)) + p.encode() for p in name.split(".")) + b"\x00"
    return tid, header + qname + struct.pack(">HH", qtype, 1)


def dns_udp(server, name, qtype=1, timeout=4):
    """Send one raw DNS query to a resolver; return parsed summary."""
    tid, packet = dns_query_packet(name, qtype)
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(timeout)
    try:
        sock.sendto(packet, (server, 53))
        data, _ = sock.recvfrom(4096)
    finally:
        sock.close()
    if len(data) < 12:
        raise IOError("short DNS response")
    r_tid, flags, _qd, ancount, _ns, _ar = struct.unpack(">HHHHHH", data[:12])
    if r_tid != tid:
        raise IOError("DNS transaction id mismatch")
    return {"rcode": flags & 0x000F, "answers": ancount,
            "truncated": bool(flags & 0x0200), "size": len(data)}


def ntp_probe(host, timeout):
    packet = b"\x1b" + 47 * b"\0"
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(timeout)
    try:
        sock.sendto(packet, (host, 123))
        data, _ = sock.recvfrom(1024)
        return len(data)
    finally:
        sock.close()


# ---------------------------------------------------------------- checks

def check_dns_system(timeout):
    out = {}
    for group, domains in (("domestic", DOMESTIC), ("open", OPEN_FOREIGN), ("filtered", FILTERED)):
        out[group] = {}
        for domain in domains:
            ok, result, ms = timed(lambda d=domain: socket.gethostbyname(d))
            out[group][domain] = {"ok": ok, "ip": result if ok else None,
                                  "error": None if ok else result, "ms": ms}
    return out


def check_dns_direct(timeout, tunnel_domain=None):
    out = {"resolvers": {}, "hijack": None, "tunnel_domain": None}
    for server in RESOLVERS:
        ok, result, ms = timed(lambda s=server: dns_udp(s, "example.com", 1, timeout))
        entry = {"ok": ok and result.get("rcode") == 0, "ms": ms}
        if ok:
            entry.update(result)
            ok2, txt, _ = timed(lambda s=server: dns_udp(s, "example.com", 16, timeout))
            entry["txt_ok"] = bool(ok2 and txt.get("rcode") == 0)
            entry["txt_size"] = txt.get("size") if ok2 else None
        else:
            entry["error"] = result
            entry["txt_ok"] = False
        out["resolvers"][server] = entry
    # Wildcard/hijack detection: a name that must not exist.
    fake = "nabz-nonexistent-%d.example.com" % random.randint(100000, 999999)
    ok, result, _ = timed(lambda: dns_udp("1.1.1.1", fake, 1, timeout))
    if ok:
        out["hijack"] = {"suspected": result["rcode"] == 0 and result["answers"] > 0,
                         "rcode": result["rcode"]}
    if tunnel_domain:
        probe = "nabz.%s" % tunnel_domain
        results = {}
        for server in RESOLVERS[:2]:
            ok, result, ms = timed(lambda s=server: dns_udp(s, probe, 16, timeout))
            results[server] = {"answered": ok, "ms": ms,
                               "detail": result if ok else str(result)}
        out["tunnel_domain"] = {"domain": tunnel_domain, "via": results}
    return out


def check_doh_dot(timeout):
    doh = {}
    endpoints = {
        "cloudflare": "https://cloudflare-dns.com/dns-query?name=example.com&type=A",
        "google": "https://dns.google/resolve?name=example.com&type=A",
    }
    for name, url in endpoints.items():
        def fetch(u=url):
            req = urllib.request.Request(u, headers={"User-Agent": UA,
                                                      "accept": "application/dns-json"})
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                return resp.status
        ok, result, ms = timed(fetch)
        doh[name] = {"ok": ok and result == 200, "ms": ms, "error": None if ok else result}
    dot = {}
    for name, host, sni in (("cloudflare", "1.1.1.1", "cloudflare-dns.com"),
                            ("google", "8.8.8.8", "dns.google"),
                            ("quad9", "9.9.9.9", "dns.quad9.net")):
        ok, result, ms = timed(lambda h=host, s=sni: tls_handshake(h, 853, s, timeout))
        dot[name] = {"ok": ok, "ms": ms, "error": None if ok else result}
    return {"doh": doh, "dot": dot}


def check_https(timeout, quick=False):
    sites = {
        "domestic": ["https://www.aparat.com/", "https://www.digikala.com/"],
        "open": ["https://example.com/", "https://www.wikipedia.org/",
                 "https://github.com/", "https://www.google.com/"],
        "filtered": ["https://www.youtube.com/", "https://x.com/",
                     "https://www.instagram.com/", "https://telegram.org/"],
        "tools": ["https://www.torproject.org/", "https://bridges.torproject.org/",
                  "https://psiphon.ca/", "https://lantern.io/"],
    }
    if quick:
        sites = {k: v[:2] for k, v in sites.items()}
    out = {}
    for group, urls in sites.items():
        out[group] = {}
        for url in urls:
            ok, result, ms = timed(lambda u=url: http_probe(u, timeout))
            entry = {"ok": False, "ms": ms}
            if ok:
                entry.update(result)
                body = (result.get("body_head") or "")
                entry["block_page_suspected"] = any(
                    w in body for w in ("دسترسی به سایت", "فیلترینگ", "پیوندها", "internet.ir"))
                entry["ok"] = result["status"] < 400 and not entry["block_page_suspected"]
                entry.pop("body_head", None)
            else:
                entry["error"] = result
            out[group][url] = entry
    return out


def check_sni(timeout):
    """Same IP, different SNI: if control passes and others die, SNI filtering."""
    out = {}
    for sni in ("cloudflare-dns.com", "www.google.com", "www.youtube.com", "x.com"):
        ok, result, ms = timed(lambda s=sni: tls_handshake("1.1.1.1", 443, s, timeout))
        out[sni] = {"ok": ok, "ms": ms, "error": None if ok else result}
    control = out["cloudflare-dns.com"]["ok"]
    blocked = [s for s in ("www.youtube.com", "x.com") if not out[s]["ok"]]
    out["_verdict"] = {"sni_filtering_suspected": bool(control and blocked),
                       "blocked_sni": blocked if control else []}
    return out


def check_ports(timeout, server=None):
    targets = [("1.1.1.1", p) for p in (443, 80, 853, 8443, 2053, 2083, 2096)]
    targets += [("8.8.8.8", 53)]
    targets += [(dc, 443) for dc in TELEGRAM_DCS]
    if server:
        host, _, port = server.rpartition(":")
        targets.append((host, int(port or 443)))
    out = {}
    for host, port in targets:
        ok, result, ms = timed(lambda h=host, p=port: tcp_connect(h, p, timeout))
        out[f"{host}:{port}"] = {"ok": ok, "ms": ms, "error": None if ok else result}
    return out


def check_misc(timeout):
    out = {}
    out["proxy_env"] = {k: os.environ[k] for k in
                        ("http_proxy", "https_proxy", "all_proxy",
                         "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY")
                        if os.environ.get(k)}
    ok, result, ms = timed(lambda: http_probe(
        "http://connectivitycheck.gstatic.com/generate_204", timeout, read=256))
    out["captive_portal"] = {"ok": ok and result.get("status") == 204, "ms": ms,
                             "status": result.get("status") if ok else None}
    ok, result, ms = timed(lambda: http_probe("https://www.cloudflare.com/cdn-cgi/trace", timeout))
    trace = {}
    if ok:
        for line in (result.get("body_head") or "").splitlines():
            if "=" in line:
                k, v = line.split("=", 1)
                trace[k.strip()] = v.strip()
    out["cloudflare_trace"] = {"ok": ok, "ms": ms, "loc": trace.get("loc"),
                               "warp": trace.get("warp"), "ip": trace.get("ip")}
    ok, result, ms = timed(lambda: ntp_probe("time.google.com", timeout))
    out["ntp_udp"] = {"ok": ok, "ms": ms, "error": None if ok else result}
    # IPv6
    ok, result, ms = timed(lambda: socket.getaddrinfo("cloudflare.com", 443, socket.AF_INET6))
    out["ipv6_dns"] = {"ok": ok, "ms": ms}
    if ok:
        ok6, _r, ms6 = timed(lambda: tcp_connect("2606:4700:4700::1111", 443, timeout))
        out["ipv6_connect"] = {"ok": ok6, "ms": ms6}
    else:
        out["ipv6_connect"] = {"ok": False, "ms": None}
    # latency / jitter to 1.1.1.1:443
    samples = []
    for _ in range(5):
        ok, _r, ms = timed(lambda: tcp_connect("1.1.1.1", 443, timeout))
        if ok:
            samples.append(ms)
    out["latency"] = {
        "samples_ms": samples,
        "median_ms": int(statistics.median(samples)) if samples else None,
        "jitter_ms": (max(samples) - min(samples)) if len(samples) > 1 else None,
        "loss": f"{5 - len(samples)}/5",
    }
    return out


# ---------------------------------------------------------------- verdict

def frac(entries):
    vals = [e.get("ok") for e in entries.values()] if isinstance(entries, dict) else []
    return (sum(1 for v in vals if v) / len(vals)) if vals else 0.0


def classify(r):
    """Return (rung, title_fa, score, methods) from raw check results."""
    domestic = max(frac(r["https"]["domestic"]), frac(r["dns_system"]["domestic"]))
    open_f = frac(r["https"]["open"])
    filtered = frac(r["https"]["filtered"])
    dns_direct = frac(r["dns_direct"]["resolvers"])
    txt = any(e.get("txt_ok") for e in r["dns_direct"]["resolvers"].values())
    doh = frac(r["doh_dot"]["doh"])
    dot = frac(r["doh_dot"]["dot"])
    sni_filter = r["sni"]["_verdict"]["sni_filtering_suspected"]
    cf = r["misc"]["cloudflare_trace"]
    telegram_dc = any(v["ok"] for k, v in r["ports"].items()
                      if k.split(":")[0] in TELEGRAM_DCS)
    port443 = r["ports"].get("1.1.1.1:443", {}).get("ok", False)
    alt_ports = any(r["ports"].get(f"1.1.1.1:{p}", {}).get("ok")
                    for p in (8443, 2053, 2083, 2096))
    tools_sites = frac(r["https"]["tools"])
    warp_on = cf.get("warp") == "on"
    loc = cf.get("loc")

    if domestic == 0 and open_f == 0 and dns_direct == 0:
        rung, title = 0, "خاموشی کامل یا قطعی شبکه‌ی محلی"
    elif domestic > 0 and open_f == 0 and dns_direct == 0:
        rung, title = 1, "فقط اینترنت ملی؛ مسیر بین‌المللی بسته‌ست"
    elif open_f == 0 and dns_direct > 0:
        rung, title = 2, "فقط DNS به بیرون می‌رسه؛ پله‌ی تونل DNS"
    elif open_f < 0.5:
        rung, title = 3, "فیلترینگ سنگین؛ فقط چند سرویس بزرگ بازن"
    elif filtered == 0:
        rung, title = 4, "فیلترینگ معمولی؛ سایت‌های باز کار می‌کنن، فیلترشده‌ها نه"
    else:
        rung, title = 5, "اینترنت باز دیده می‌شه؛ یا فیلتر نیست یا فیلترشکن روشنه"

    score = int(round(100 * (0.15 * domestic + 0.30 * open_f + 0.20 * filtered
                             + 0.15 * dns_direct + 0.10 * max(doh, dot)
                             + 0.10 * tools_sites)))

    def verdict(level):
        return {3: "به‌احتمال زیاد کار می‌کنه", 2: "ممکنه کار کنه",
                1: "شانسش کمه", 0: "کار نمی‌کنه"}[level]

    methods = []
    def add(name, level, why):
        methods.append({"method": name, "level": level,
                        "verdict": verdict(level), "why": why})

    add("اتصال مستقیم بدون فیلترشکن",
        3 if filtered > 0.5 else (2 if filtered > 0 else 0),
        "سایت‌های فیلترشده مستقیم باز شدن" if filtered > 0.5 else
        "سایت‌های فیلترشده مستقیم باز نشدن")
    add("DNS امن (DoH و DoT)",
        3 if (doh > 0 or dot > 0) else (1 if dns_direct > 0 else 0),
        "DoH یا DoT جواب داد" if (doh > 0 or dot > 0) else "DoH و DoT جواب ندادن")
    add("وارپ Cloudflare (1.1.1.1)",
        3 if warp_on else (2 if (cf.get("ok") and port443) else (1 if cf.get("ok") else 0)),
        "همین الان WARP روشنه" if warp_on else
        ("کلودفلر در دسترسه" if cf.get("ok") else "کلودفلر در دسترس نیست"))
    add("تور با پل Snowflake و obfs4 و WebTunnel",
        3 if tools_sites > 0.5 else (2 if open_f > 0 else (1 if dns_direct > 0 else 0)),
        "سایت تور و پل‌ها بازن" if tools_sites > 0.5 else
        ("بخشی از اینترنت بازه" if open_f > 0 else "مسیر وب به بیرون بسته‌ست"))
    add("سایفون و Lantern و BeePass",
        3 if tools_sites > 0.5 else (2 if open_f > 0.25 else (1 if dns_direct > 0 else 0)),
        "سایت سایفون و Lantern بازن" if tools_sites > 0.5 else
        "به شبکه‌ی این ابزارها از اینجا نمی‌شه مطمئن بود")
    add("سرور شخصی Reality و XHTTP روی پورت ۴۴۳",
        3 if (port443 and open_f > 0.25) else (2 if port443 else (1 if alt_ports else 0)),
        ("پورت ۴۴۳ بازه" + (" ولی فیلتر SNI دیده شد؛ Reality و uTLS لازم دارید" if sni_filter else ""))
        if port443 else "پورت ۴۴۳ به بیرون بسته‌ست")
    add("کانفیگ پشت کلودفلر و پورت‌های جایگزین",
        3 if (cf.get("ok") and alt_ports) else (2 if cf.get("ok") else 0),
        "کلودفلر و پورت‌های جایگزینش بازن" if (cf.get("ok") and alt_ports) else
        ("کلودفلر بازه" if cf.get("ok") else "کلودفلر بسته‌ست"))
    add("تونل DNS (dnstt و SlipNet و MasterDnsVPN و VayDNS)",
        3 if (dns_direct > 0.5 and txt) else (2 if dns_direct > 0 else 0),
        "رزولور خارجی روی UDP پورت ۵۳ جواب داد و TXT هم رد شد" if (dns_direct > 0.5 and txt) else
        ("بعضی رزولورهای خارجی جواب دادن" if dns_direct > 0 else
         "هیچ رزولور خارجی روی UDP پورت ۵۳ جواب نداد"))
    add("پروکسی تلگرام (MTProto)",
        3 if telegram_dc else (1 if open_f > 0 else 0),
        "سرورهای تلگرام مستقیم در دسترسن" if telegram_dc else
        "سرورهای تلگرام مستقیم جواب ندادن")
    add("پیام آفلاین و مش (bitchat و Briar و Bridgefy)",
        2, "به اینترنت نیاز نداره؛ به آدم نزدیک با همون اپ نیاز داره")
    add("ماهواره (Starlink)",
        2 if rung <= 1 else 1,
        "تنها راه خاموشی کامله، ولی بسته و در ایران پرریسک و بدون مجوزه")

    notes = []
    proxy_env = r["misc"].get("proxy_env") or {}
    if proxy_env:
        notes.append("پروکسی محلی روی سیستم فعاله (%s)؛ نتیجه مال پروکسیه، نه شبکه‌ی "
                     "واقعی. پروکسی رو خاموش و متغیرهای محیطی‌ش رو پاک کنید و دوباره "
                     "اجرا کنید." % ", ".join(sorted(set(proxy_env.values()))))
    if warp_on or (loc and loc != "IR"):
        notes.append("به نظر میاد فیلترشکن یا WARP روشنه (موقعیت خروجی: %s). "
                     "برای سنجش شبکه‌ی واقعی خاموشش کنید و دوباره اجرا کنید." % (loc or "?"))
    if not r["sni"]["cloudflare-dns.com"]["ok"]:
        notes.append("تست SNI نامشخصه، چون اسم کنترلی هم وصل نشد؛ یعنی TLS مستقیم به "
                     "1.1.1.1 خودش گیر داره و از این تست نمی‌شه فیلتر SNI رو نتیجه گرفت.")
    if sni_filter:
        notes.append("فیلتر SNI دیده شد: به یک آی‌پی با اسم‌های %s وصل نشد ولی اسم کنترلی وصل شد."
                     % " و ".join(r["sni"]["_verdict"]["blocked_sni"]))
    hijack = r["dns_direct"].get("hijack")
    if hijack and hijack.get("suspected"):
        notes.append("دست‌کاری DNS مشکوکه: دامنه‌ی ناموجود هم جواب گرفت.")
    if r["misc"]["ipv6_connect"]["ok"]:
        notes.append("IPv6 به بیرون کار می‌کنه؛ بعضی وقتا راه جدا از IPv4 بازه.")
    tcp_ms = [e["ms"] for e in r["ports"].values() if e.get("ok") and e.get("ms") is not None]
    instant = [m for m in tcp_ms if m <= 1]
    if len(instant) >= 6:
        notes.append("بیشتر پورت‌ها در ۰ تا ۱ میلی‌ثانیه وصل شدن؛ یعنی یک پروکسی محلی "
                     "اتصال‌ها رو خودش قبول می‌کنه و نتیجه‌ی پورت‌ها مال شبکه‌ی واقعی نیست.")
    if len(tcp_ms) >= 6 and max(tcp_ms) <= 2 and not r["sni"]["cloudflare-dns.com"]["ok"]:
        notes.append("همه‌ی پورت‌ها آنی وصل شدن ولی TLS مستقیم نشد؛ احتمالاً یک پروکسی "
                     "وسط راهه و نتیجه‌ی پورت و SNI قابل اعتماد نیست.")
    lat = r["misc"]["latency"]
    if lat["median_ms"] is not None:
        notes.append("تأخیر تا 1.1.1.1 حدود %s میلی‌ثانیه‌ست (نوسان %s، گم‌شدن %s)."
                     % (fa_digits(lat["median_ms"]), fa_digits(lat["jitter_ms"]),
                        fa_digits(lat["loss"])))
    return {"rung": rung, "title": title, "score": score,
            "methods": methods, "notes": notes,
            "exit_loc": loc, "warp": cf.get("warp")}


# ---------------------------------------------------------------- report

ICON = {True: "✅", False: "❌"}
LEVEL_ICON = {3: "🟢", 2: "🟡", 1: "🟠", 0: "🔴"}


def report_fa(r, v):
    lines = []
    lines.append("=" * 56)
    lines.append("نبض شبکه — وضعیت اینترنت فعلی")
    lines.append("=" * 56)
    lines.append("پله‌ی شبکه: %s از ۵ — %s" % (fa_digits(v["rung"]), v["title"]))
    lines.append("امتیاز اتصال: %s از ۱۰۰" % fa_digits(v["score"]))
    if v["exit_loc"]:
        lines.append("موقعیت خروجی دیده‌شده: %s%s" % (
            v["exit_loc"], " (WARP روشن)" if v["warp"] == "on" else ""))
    lines.append("")
    lines.append("راه‌های دور زدن و شانس هر کدوم:")
    for m in v["methods"]:
        lines.append("  %s %-46s %s" % (LEVEL_ICON[m["level"]], m["method"], m["verdict"]))
        lines.append("      %s" % m["why"])
    lines.append("")
    lines.append("جزئیات تست‌ها:")
    def group(title, entries, key=lambda k: k):
        lines.append("  %s" % title)
        for name, e in entries.items():
            if name.startswith("_"):
                continue
            lines.append("    %s %-42s %s" % (
                ICON[bool(e.get("ok"))], key(name),
                ("%dms" % e["ms"]) if e.get("ms") is not None else ""))
    group("سایت‌های داخلی:", r["https"]["domestic"])
    group("سایت‌های خارجی باز:", r["https"]["open"])
    group("سایت‌های معمولاً فیلترشده:", r["https"]["filtered"])
    group("سایت ابزارها (تور، سایفون، Lantern):", r["https"]["tools"])
    group("رزولور خارجی روی UDP پورت ۵۳ (تونل DNS):", r["dns_direct"]["resolvers"])
    group("DNS امن DoH:", r["doh_dot"]["doh"])
    group("DNS امن DoT:", r["doh_dot"]["dot"])
    group("فیلتر SNI (یک آی‌پی، اسم‌های مختلف):", r["sni"])
    group("پورت‌ها:", r["ports"])
    if v["notes"]:
        lines.append("")
        lines.append("نکته‌ها:")
        for n in v["notes"]:
            lines.append("  • %s" % n)
    lines.append("")
    lines.append("این نتیجه مال همین شبکه و همین لحظه‌ست؛ اپراتور و شهر و ساعت عوضش می‌کنه.")
    return "\n".join(lines)


def report_html(r, v):
    rows = "".join(
        "<tr><td>%s %s</td><td>%s</td><td>%s</td></tr>" % (
            LEVEL_ICON[m["level"]], html.escape(m["method"]),
            html.escape(m["verdict"]), html.escape(m["why"]))
        for m in v["methods"])
    notes = "".join("<li>%s</li>" % html.escape(n) for n in v["notes"])
    return """<!DOCTYPE html>
<html lang="fa" dir="rtl"><head><meta charset="utf-8">
<title>نبض شبکه</title>
<style>@import url("https://fonts.googleapis.com/css2?family=Vazirmatn:wght@400;700&display=swap");body{font-family:Vazirmatn,Tahoma,sans-serif;background:#0b0f14;color:#e5e7eb;
padding:2rem;line-height:2}table{border-collapse:collapse;width:100%%}
td,th{border:1px solid #1f2937;padding:.4rem .7rem;text-align:right}</style></head>
<body><h1>نبض شبکه — وضعیت اینترنت فعلی</h1>
<p><strong>پله‌ی شبکه: %s از ۵ — %s</strong><br>امتیاز اتصال: %s از ۱۰۰</p>
<table><tr><th>راه</th><th>شانس</th><th>دلیل</th></tr>%s</table>
<ul>%s</ul>
<p>این نتیجه مال همین شبکه و همین لحظه‌ست.</p></body></html>""" % (
        fa_digits(v["rung"]), html.escape(v["title"]),
        fa_digits(v["score"]), rows, notes)


# ---------------------------------------------------------------- main

def run(timeout=5, quick=False, server=None, tunnel_domain=None):
    jobs = {
        "dns_system": lambda: check_dns_system(timeout),
        "dns_direct": lambda: check_dns_direct(timeout, tunnel_domain),
        "doh_dot": lambda: check_doh_dot(timeout),
        "https": lambda: check_https(timeout, quick),
        "sni": lambda: check_sni(timeout),
        "ports": lambda: check_ports(timeout, server),
        "misc": lambda: check_misc(timeout),
    }
    results = {}
    with concurrent.futures.ThreadPoolExecutor(max_workers=len(jobs)) as pool:
        futures = {pool.submit(fn): name for name, fn in jobs.items()}
        for fut in concurrent.futures.as_completed(futures):
            results[futures[fut]] = fut.result()
    return results


def main(argv=None):
    ap = argparse.ArgumentParser(description="نبض شبکه؛ بررسی وضعیت اینترنت و راه‌های دور زدن فیلترینگ")
    ap.add_argument("--json", action="store_true", help="خروجی JSON")
    ap.add_argument("--html", metavar="FILE", help="نوشتن گزارش HTML در فایل")
    ap.add_argument("--quick", action="store_true", help="تست کمتر و سریع‌تر")
    ap.add_argument("--timeout", type=float, default=5, help="مهلت هر تست به ثانیه")
    ap.add_argument("--server", metavar="HOST:PORT", help="سرور شخصی شما برای تست پورت")
    ap.add_argument("--tunnel-domain", metavar="DOMAIN", help="دامنه‌ی تونل DNS شما")
    ap.add_argument("--operator", default="", help="اپراتور اینترنت، برای گزارش")
    ap.add_argument("--city", default="", help="شهر، برای گزارش")
    ap.add_argument("--include-ip", action="store_true",
                    help="آی‌پی خروجی هم در گزارش باشد (پیش‌فرض: نه)")
    args = ap.parse_args(argv)

    results = run(timeout=args.timeout, quick=args.quick,
                  server=args.server, tunnel_domain=args.tunnel_domain)
    verdict = classify(results)
    # Privacy: never export the exit IP unless explicitly asked.
    trace = results.get("misc", {}).get("cloudflare_trace", {})
    if not getattr(args, "include_ip", False):
        trace.pop("ip", None)
    payload = {"tool": "NetStatus", "version": VERSION,
               "platform": platform.platform(),
               "time": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
               "operator": args.operator, "city": args.city,
               "verdict": verdict, "checks": results}
    if args.html:
        with open(args.html, "w", encoding="utf-8") as fh:
            fh.write(report_html(results, verdict))
    if args.json:
        print(json.dumps(payload, ensure_ascii=False, indent=2))
    else:
        print(report_fa(results, verdict))
        if args.html:
            print("\nگزارش HTML نوشته شد: %s" % args.html)
    return 0


if __name__ == "__main__":
    sys.exit(main())
