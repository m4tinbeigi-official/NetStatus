#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""NetStatus desktop app — one click, see your network status.

Windows, macOS, Linux. Standard library only (tkinter).
Run:  python3 netstatus_gui.py
Build a standalone app with PyInstaller (see .github/workflows/build.yml).
"""

import json
import platform
import threading
import time
import tkinter as tk
import urllib.parse
import webbrowser
from tkinter import filedialog, messagebox, ttk

import netstatus

REPO = "m4tinbeigi-official/NetStatus"
LEVEL_ICON = {3: "🟢", 2: "🟡", 1: "🟠", 0: "🔴"}


class App(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title("NetStatus — وضعیت شبکه")
        self.geometry("760x640")
        self.payload = None

        top = ttk.Frame(self, padding=12)
        top.pack(fill="x")
        ttk.Label(top, text="NetStatus — وضعیت اینترنت شما",
                  font=("TkDefaultFont", 16, "bold")).pack(anchor="w")
        ttk.Label(top, text="برای نتیجه‌ی درست، فیلترشکن و پروکسی را خاموش کنید.",
                  foreground="#666").pack(anchor="w")

        form = ttk.Frame(self, padding=(12, 0))
        form.pack(fill="x")
        ttk.Label(form, text="اپراتور (اختیاری):").grid(row=0, column=0, sticky="w")
        self.operator = ttk.Entry(form, width=22)
        self.operator.grid(row=0, column=1, padx=6)
        ttk.Label(form, text="شهر (اختیاری):").grid(row=0, column=2, sticky="w")
        self.city = ttk.Entry(form, width=22)
        self.city.grid(row=0, column=3, padx=6)

        bar = ttk.Frame(self, padding=12)
        bar.pack(fill="x")
        self.run_btn = ttk.Button(bar, text="بررسی وضعیت شبکه", command=self.start)
        self.run_btn.pack(side="left")
        self.export_btn = ttk.Button(bar, text="ذخیره‌ی گزارش JSON",
                                     command=self.export, state="disabled")
        self.export_btn.pack(side="left", padx=6)
        self.submit_btn = ttk.Button(bar, text="ارسال به گیت‌هاب برای تحلیل",
                                     command=self.submit, state="disabled")
        self.submit_btn.pack(side="left")

        self.headline = ttk.Label(self, text="هنوز بررسی نشده است.",
                                  font=("TkDefaultFont", 13, "bold"), padding=(12, 4))
        self.headline.pack(anchor="w")

        cols = ("method", "verdict", "why")
        self.tree = ttk.Treeview(self, columns=cols, show="headings", height=12)
        for col, title, width in (("method", "راه", 300),
                                  ("verdict", "شانس", 170),
                                  ("why", "دلیل", 260)):
            self.tree.heading(col, text=title)
            self.tree.column(col, width=width)
        self.tree.pack(fill="both", expand=True, padx=12)

        self.notes = tk.Text(self, height=6, wrap="word")
        self.notes.pack(fill="x", padx=12, pady=12)

    # ------------------------------------------------------------ actions
    def start(self):
        self.run_btn.config(state="disabled", text="در حال بررسی…")
        self.headline.config(text="در حال بررسی شبکه… حدود نیم دقیقه طول می‌کشد.")
        threading.Thread(target=self._work, daemon=True).start()

    def _work(self):
        try:
            results = netstatus.run(timeout=5)
            verdict = netstatus.classify(results)
            # Privacy: drop the exit IP from anything exported or submitted.
            results.get("misc", {}).get("cloudflare_trace", {}).pop("ip", None)
            self.payload = {
                "tool": "NetStatus", "version": netstatus.VERSION,
                "platform": platform.platform(),
                "time": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
                "operator": self.operator.get().strip(),
                "city": self.city.get().strip(),
                "verdict": verdict, "checks": results,
            }
            self.after(0, self._show, verdict)
        except Exception as exc:  # noqa: BLE001
            self.after(0, lambda: messagebox.showerror("خطا", str(exc)))
            self.after(0, self._reset)

    def _reset(self):
        self.run_btn.config(state="normal", text="بررسی وضعیت شبکه")

    def _show(self, verdict):
        self._reset()
        self.headline.config(
            text="پله‌ی شبکه: %s از ۵ — %s | امتیاز اتصال: %s از ۱۰۰" % (
                netstatus.fa_digits(verdict["rung"]), verdict["title"],
                netstatus.fa_digits(verdict["score"])))
        for row in self.tree.get_children():
            self.tree.delete(row)
        for m in verdict["methods"]:
            self.tree.insert("", "end", values=(
                "%s %s" % (LEVEL_ICON[m["level"]], m["method"]),
                m["verdict"], m["why"]))
        self.notes.delete("1.0", "end")
        for note in verdict["notes"]:
            self.notes.insert("end", "• %s\n" % note)
        self.export_btn.config(state="normal")
        self.submit_btn.config(state="normal")

    def export(self):
        path = filedialog.asksaveasfilename(
            defaultextension=".json", filetypes=[("JSON", "*.json")],
            initialfile="netstatus-report.json")
        if path:
            with open(path, "w", encoding="utf-8") as fh:
                json.dump(self.payload, fh, ensure_ascii=False, indent=2)
            messagebox.showinfo("ذخیره شد", path)

    def submit(self):
        """Open a prefilled GitHub issue; full JSON goes to the clipboard."""
        v = self.payload["verdict"]
        title = "گزارش NetStatus: پله %s، امتیاز %s%s%s" % (
            netstatus.fa_digits(v["rung"]), netstatus.fa_digits(v["score"]),
            ("، " + self.payload["operator"]) if self.payload["operator"] else "",
            ("، " + self.payload["city"]) if self.payload["city"] else "")
        summary = "\n".join(
            "- %s %s: %s" % (LEVEL_ICON[m["level"]], m["method"], m["verdict"])
            for m in v["methods"])
        body = ("پله‌ی شبکه: %s از ۵ — %s\nامتیاز اتصال: %s از ۱۰۰\n"
                "اپراتور: %s\nشهر: %s\n\n%s\n\n"
                "گزارش کامل JSON را اینجا بچسبانید (در کلیپ‌بورد کپی شده است):\n\n"
                "```json\n\n```\n") % (
            netstatus.fa_digits(v["rung"]), v["title"],
            netstatus.fa_digits(v["score"]),
            self.payload["operator"] or "-", self.payload["city"] or "-", summary)
        self.clipboard_clear()
        self.clipboard_append(json.dumps(self.payload, ensure_ascii=False, indent=2))
        url = "https://github.com/%s/issues/new?%s" % (
            REPO, urllib.parse.urlencode(
                {"title": title, "body": body, "labels": "report"}))
        webbrowser.open(url)
        messagebox.showinfo(
            "ارسال به گیت‌هاب",
            "صفحه‌ی گزارش در مرورگر باز شد و JSON کامل در کلیپ‌بورد است؛ "
            "داخل کادر json بچسبانید و Submit را بزنید.")


if __name__ == "__main__":
    App().mainloop()
