// NetStatus web checker — browser-limited version of the desktop app.
// Browsers cannot send UDP/53, raw TLS or port probes, so DNS-tunnel and
// SNI verdicts here are indirect. The desktop app does the full check.
"use strict";

const REPO = "m4tinbeigi-official/NetStatus";
const SITES = {
  domestic: ["https://www.aparat.com/", "https://www.digikala.com/"],
  open: ["https://example.com/", "https://www.wikipedia.org/",
         "https://github.com/", "https://www.google.com/"],
  filtered: ["https://www.youtube.com/", "https://x.com/",
             "https://www.instagram.com/", "https://telegram.org/"],
  tools: ["https://www.torproject.org/", "https://bridges.torproject.org/",
          "https://psiphon.ca/", "https://lantern.io/"],
};
let payload = null;

// Persian digits for every number shown in Persian text; JSON stays numeric.
const fa = (value) => String(value).replace(/[0-9]/g, (d) => "۰۱۲۳۴۵۶۷۸۹"[d]);

async function probeOnce(url, timeoutMs) {
  const start = performance.now();
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    // no-cors: an opaque response still proves reachability.
    await fetch(url, { mode: "no-cors", cache: "no-store", signal: ctrl.signal });
    return { ok: true, ms: Math.round(performance.now() - start) };
  } catch (e) {
    // Browsers hide the real cause: Safari says "TypeError: Load failed",
    // Chrome "TypeError: Failed to fetch" for DNS/TLS/reset/block alike.
    // That is a network failure, not a code TypeError, so report it as one
    // and keep the raw browser wording only as a diagnostic field.
    return {
      ok: false,
      ms: Math.round(performance.now() - start),
      error: e && e.name === "AbortError" ? "timeout" : "network_error",
      browser_error: String(e),
    };
  } finally {
    clearTimeout(timer);
  }
}

async function probe(url, timeoutMs = 6000) {
  const first = await probeOnce(url, timeoutMs);
  if (first.ok) return { ...first, attempts: 1 };
  // Second chance on the same host with a light path. A heavy homepage can
  // be reset by bot mitigation or a transient drop (seen with x.com on
  // Safari) while the host itself is reachable; the favicon keeps the same
  // DNS/SNI, so a filtered host still fails both attempts.
  const favicon = new URL("/favicon.ico", url).href;
  const second = await probeOnce(favicon, 4000);
  if (second.ok) {
    return { ok: true, ms: second.ms, attempts: 2, via: "favicon",
             first_error: first.error };
  }
  return { ...second, attempts: 2, first_error: first.error };
}

async function dohProbe() {
  const start = performance.now();
  try {
    const r = await fetch(
      "https://cloudflare-dns.com/dns-query?name=example.com&type=A",
      { headers: { accept: "application/dns-json" }, cache: "no-store" });
    return { ok: r.ok, ms: Math.round(performance.now() - start) };
  } catch (e) {
    return { ok: false, ms: Math.round(performance.now() - start),
             error: "network_error", browser_error: String(e) };
  }
}

async function traceProbe() {
  try {
    const r = await fetch("https://www.cloudflare.com/cdn-cgi/trace", { cache: "no-store" });
    const text = await r.text();
    const out = {};
    for (const line of text.split("\n")) {
      const i = line.indexOf("=");
      if (i > 0) out[line.slice(0, i).trim()] = line.slice(i + 1).trim();
    }
    // Privacy: never keep the exit IP in the report.
    return { ok: true, loc: out.loc || null, warp: out.warp || null };
  } catch (e) {
    return { ok: false, loc: null, warp: null };
  }
}

const frac = (entries) => {
  const vals = Object.values(entries).map((e) => e.ok);
  return vals.length ? vals.filter(Boolean).length / vals.length : 0;
};

function classify(checks) {
  const domestic = frac(checks.https.domestic);
  const open = frac(checks.https.open);
  const filtered = frac(checks.https.filtered);
  const tools = frac(checks.https.tools);
  const doh = checks.doh.ok;
  const trace = checks.trace;

  let rung, title;
  if (domestic === 0 && open === 0) { rung = 0; title = "خاموشی کامل یا قطعی شبکه‌ی محلی"; }
  else if (domestic > 0 && open === 0) { rung = 1; title = "فقط اینترنت ملی؛ مسیر بین‌المللی بسته‌ست"; }
  else if (open < 0.5) { rung = 3; title = "فیلترینگ سنگین؛ فقط چند سرویس بزرگ بازن"; }
  else if (filtered === 0) { rung = 4; title = "فیلترینگ معمولی؛ سایت‌های باز کار می‌کنن، فیلترشده‌ها نه"; }
  else { rung = 5; title = "اینترنت باز دیده می‌شه؛ یا فیلتر نیست یا فیلترشکن روشنه"; }

  const score = Math.round(100 * (0.2 * domestic + 0.35 * open + 0.25 * filtered +
                                  0.1 * tools + 0.1 * (doh ? 1 : 0)));
  const verdict = (l) => ["کار نمی‌کنه", "شانسش کمه", "ممکنه کار کنه", "به‌احتمال زیاد کار می‌کنه"][l];
  const methods = [];
  const add = (method, level, why) => methods.push({ method, level, verdict: verdict(level), why });

  add("اتصال مستقیم بدون فیلترشکن", filtered > 0.5 ? 3 : filtered > 0 ? 2 : 0,
      filtered > 0 ? "سایت‌های فیلترشده مستقیم باز شدن" : "سایت‌های فیلترشده مستقیم باز نشدن");
  add("DNS امن (DoH)", doh ? 3 : 1, doh ? "DoH جواب داد" : "DoH جواب نداد");
  add("وارپ Cloudflare (1.1.1.1)", trace.warp === "on" ? 3 : trace.ok ? 2 : 0,
      trace.warp === "on" ? "همین الان WARP روشنه" : trace.ok ? "کلودفلر در دسترسه" : "کلودفلر در دسترس نیست");
  add("تور با پل Snowflake و obfs4 و WebTunnel", tools > 0.5 ? 3 : open > 0 ? 2 : 0,
      tools > 0.5 ? "سایت تور و پل‌ها بازن" : "از مرورگر نمی‌شه پل‌ها رو مستقیم سنجید");
  add("سایفون و Lantern و BeePass", tools > 0.5 ? 3 : open > 0.25 ? 2 : 1,
      tools > 0.5 ? "سایت سایفون و Lantern بازن" : "اپ‌ها به سرور خودشون وصل می‌شن، نه سایت‌شون");
  add("سرور شخصی Reality و XHTTP", open > 0.25 ? 3 : open > 0 ? 2 : 0,
      "از مرورگر پورت و SNI قابل سنجش نیست؛ اپ دسکتاپ دقیق‌تر می‌گه");
  add("تونل DNS (dnstt و SlipNet و MasterDnsVPN)", open > 0 ? 2 : 1,
      "مرورگر روی UDP پورت ۵۳ نمی‌فرسته؛ برای سنجش واقعی اپ دسکتاپ رو اجرا کنید");
  add("پیام آفلاین و مش (bitchat و Briar)", 2,
      "به اینترنت نیاز نداره؛ به آدم نزدیک با همون اپ نیاز داره");

  const notes = [];
  if (trace.warp === "on" || (trace.loc && trace.loc !== "IR")) {
    notes.push("به نظر میاد فیلترشکن یا WARP روشنه (موقعیت خروجی: " + (trace.loc || "?") +
               "). برای سنجش شبکه‌ی واقعی خاموشش کنید و دوباره اجرا کنید.");
  }
  notes.push("نسخه‌ی وب محدودیت مرورگر داره؛ تونل DNS و پورت و SNI فقط در اپ دسکتاپ سنجیده می‌شن.");
  return { rung, title, score, methods, notes, exit_loc: trace.loc, warp: trace.warp };
}

async function run() {
  const btn = document.getElementById("run");
  btn.disabled = true;
  btn.textContent = "در حال بررسی…";
  document.getElementById("headline").textContent = "در حال بررسی شبکه…";
  const https = {};
  await Promise.all(Object.entries(SITES).map(async ([group, urls]) => {
    https[group] = {};
    await Promise.all(urls.map(async (url) => { https[group][url] = await probe(url); }));
  }));
  const checks = { https, doh: await dohProbe(), trace: await traceProbe() };
  const verdict = classify(checks);
  payload = {
    tool: "NetStatus", version: "web-1.0.1", platform: navigator.userAgent,
    time: new Date().toISOString(),
    operator: document.getElementById("operator").value.trim(),
    city: document.getElementById("city").value.trim(),
    verdict, checks,
  };
  show(verdict, checks);
  btn.disabled = false;
  btn.textContent = "بررسی وضعیت شبکه";
  document.getElementById("download").disabled = false;
  document.getElementById("submit").disabled = false;
}

function show(verdict, checks) {
  document.getElementById("headline").textContent =
    "پله‌ی شبکه: " + fa(verdict.rung) + " از ۵ — " + verdict.title +
    " | امتیاز اتصال: " + fa(verdict.score) + " از ۱۰۰";
  const icons = ["🔴", "🟠", "🟡", "🟢"];
  const tbody = document.querySelector("#methods tbody");
  tbody.innerHTML = "";
  for (const m of verdict.methods) {
    const tr = document.createElement("tr");
    tr.innerHTML = "<td>" + icons[m.level] + " " + m.method + "</td><td>" +
                   m.verdict + "</td><td>" + m.why + "</td>";
    tbody.appendChild(tr);
  }
  document.getElementById("methods").hidden = false;
  document.getElementById("notes").innerHTML =
    verdict.notes.map((n) => "<li>" + n + "</li>").join("");
  document.getElementById("details").textContent = JSON.stringify(checks, null, 2);
}

function download() {
  const blob = new Blob([JSON.stringify(payload, null, 2)], { type: "application/json" });
  const a = document.createElement("a");
  a.href = URL.createObjectURL(blob);
  a.download = "netstatus-report.json";
  a.click();
  URL.revokeObjectURL(a.href);
}

async function submit() {
  const v = payload.verdict;
  const title = "گزارش NetStatus: پله " + fa(v.rung) + "، امتیاز " + fa(v.score) +
    (payload.operator ? "، " + payload.operator : "") +
    (payload.city ? "، " + payload.city : "");
  const summary = v.methods.map((m) => "- " + m.method + ": " + m.verdict).join("\n");
  const body = "پله‌ی شبکه: " + fa(v.rung) + " از ۵ — " + v.title +
    "\nامتیاز اتصال: " + fa(v.score) + " از ۱۰۰\nاپراتور: " + (payload.operator || "-") +
    "\nشهر: " + (payload.city || "-") + "\n\n" + summary +
    "\n\nگزارش کامل JSON را اینجا بچسبانید (در کلیپ‌بورد کپی شده است):\n\n```json\n\n```\n";
  try { await navigator.clipboard.writeText(JSON.stringify(payload, null, 2)); } catch (e) { /* ignore */ }
  const url = "https://github.com/" + REPO + "/issues/new?title=" +
    encodeURIComponent(title) + "&body=" + encodeURIComponent(body) + "&labels=report";
  window.open(url, "_blank");
  alert("صفحه‌ی گزارش در گیت‌هاب باز شد و JSON کامل در کلیپ‌بورد است؛ داخل کادر json بچسبانید و Submit را بزنید.");
}

if (typeof document !== "undefined") {
  document.getElementById("run").addEventListener("click", run);
  document.getElementById("download").addEventListener("click", download);
  document.getElementById("submit").addEventListener("click", submit);
}

// For the Node test suite; browsers ignore this.
if (typeof module !== "undefined" && module.exports) {
  module.exports = { fa, probe, classify };
}
