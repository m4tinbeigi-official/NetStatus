package ir.m4tinbeigi.netstatus;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * NetStatus Android — full network check from the user's own phone.
 * Persian UI in Vazirmatn, Persian digits, no data leaves the device
 * unless the user copies/shares the report.
 */
public class MainActivity extends Activity {
    static final int BG = Color.rgb(11, 15, 20);
    static final int CARD = Color.rgb(15, 23, 42);
    static final int TEXT = Color.rgb(229, 231, 235);
    static final int MUTED = Color.rgb(156, 163, 175);
    static final int ACCENT = Color.rgb(245, 158, 11);
    static final int GREEN = Color.rgb(74, 222, 128);
    static final int RED = Color.rgb(248, 113, 113);
    static final int YELLOW = Color.rgb(251, 191, 36);

    Typeface font, fontBold;
    LinearLayout groupsBox;
    TextView headline, problemsView, methodsView, detailsView;
    Button runBtn, copyBtn, shareBtn;
    EditText operatorInput, cityInput;
    ProgressBar progress;
    JSONObject payload;
    String reportText = "";
    final AtomicInteger done = new AtomicInteger();
    volatile int total = 1;

    static String fa(Object v) {
        String s = String.valueOf(v);
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= '0' && c <= '9') b.append("۰۱۲۳۴۵۶۷۸۹".charAt(c - '0'));
            else if (c == '.') b.append('٫');
            else b.append(c);
        }
        return b.toString();
    }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    TextView tv(String text, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(bold ? fontBold : font);
        t.setLineSpacing(0, 1.35f);
        return t;
    }

    Button btn(String text, boolean primary) {
        Button b = new Button(this);
        b.setText(text);
        b.setTypeface(fontBold);
        b.setTextColor(primary ? Color.rgb(17, 24, 39) : TEXT);
        b.setBackgroundColor(primary ? ACCENT : Color.rgb(31, 41, 55));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        font = Typeface.createFromAsset(getAssets(), "fonts/Vazirmatn-Regular.ttf");
        fontBold = Typeface.createFromAsset(getAssets(), "fonts/Vazirmatn-Bold.ttf");

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setPadding(dp(16), dp(18), dp(16), dp(32));
        scroll.addView(root);

        root.addView(tv("NetStatus — بررسی کامل شبکه", 23, TEXT, true));
        root.addView(tv("از دید کاربر: چی بازه، چی بسته‌ست، مشکل دقیقاً کجاست و هر راه دور زدن چقدر شانس داره. هیچ داده‌ای از گوشی بیرون نمی‌ره، مگر خودت گزارش رو بفرستی.", 14, MUTED, false));
        TextView warn = tv("برای نتیجه‌ی واقعی، فیلترشکن و پروکسی رو خاموش کن و بعد تست رو بزن. اگه روشن بمونه، نتیجه مال خروجی فیلترشکنه، نه شبکه‌ی خودت.", 14, YELLOW, true);
        warn.setPadding(0, dp(10), 0, dp(4));
        root.addView(warn);

        operatorInput = input("اپراتور (اختیاری) — مثلاً همراه اول");
        cityInput = input("شهر (اختیاری) — مثلاً تهران");
        root.addView(operatorInput);
        root.addView(cityInput);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        runBtn = btn("شروع تست کامل", true);
        copyBtn = btn("کپی گزارش", false);
        shareBtn = btn("اشتراک‌گذاری", false);
        copyBtn.setEnabled(false);
        shareBtn.setEnabled(false);
        bar.addView(runBtn); bar.addView(copyBtn); bar.addView(shareBtn);
        root.addView(bar);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setVisibility(View.GONE);
        root.addView(progress);

        headline = tv("هنوز تستی گرفته نشده.", 17, TEXT, true);
        headline.setPadding(0, dp(12), 0, dp(4));
        root.addView(headline);

        groupsBox = new LinearLayout(this);
        groupsBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(groupsBox);

        problemsView = tv("", 14, TEXT, false);
        methodsView = tv("", 14, TEXT, false);
        detailsView = tv("", 11, MUTED, false);
        detailsView.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        detailsView.setGravity(Gravity.LEFT);
        root.addView(problemsView);
        root.addView(methodsView);
        root.addView(detailsView);
        root.addView(tv("ساخته‌شده توسط ریک سانچز · t.me/m4tinbeigi", 12, MUTED, false));

        runBtn.setOnClickListener(v -> runAll());
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("NetStatus", reportText));
            toast("گزارش کپی شد؛ بفرستش برای ریک سانچز ۱۳۸.");
        });
        shareBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "گزارش NetStatus");
            i.putExtra(Intent.EXTRA_TEXT, reportText);
            startActivity(Intent.createChooser(i, "ارسال گزارش NetStatus"));
        });
        setContentView(scroll);
    }

    EditText input(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(MUTED);
        e.setTextColor(TEXT);
        e.setTypeface(font);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setBackgroundColor(CARD);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(5), 0, dp(5));
        e.setLayoutParams(lp);
        return e;
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    LinearLayout group(String title) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackgroundColor(CARD);
        g.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(6), 0, dp(6));
        g.setLayoutParams(lp);
        g.addView(tv(title, 15, ACCENT, true));
        runOnUiThread(() -> groupsBox.addView(g));
        return g;
    }

    TextView row(LinearLayout g, String name) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        TextView n = tv(name, 14, TEXT, false);
        n.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView res = tv("در حال تست…", 13, YELLOW, false);
        r.addView(n); r.addView(res);
        runOnUiThread(() -> g.addView(r));
        return res;
    }

    void setRes(TextView res, JSONObject r, String extra) {
        boolean ok = r.optBoolean("ok");
        String s = (ok ? "✅ باز" : "❌ بسته");
        if (r.has("ms") && !r.isNull("ms")) s += " · " + fa(r.optLong("ms")) + " میلی‌ثانیه";
        if (extra != null && !extra.isEmpty()) s += " · " + extra;
        final String text = s;
        runOnUiThread(() -> {
            res.setText(text);
            res.setTextColor(ok ? GREEN : RED);
            progress.setProgress(Math.round(100f * done.incrementAndGet() / total));
        });
    }

    // ------------------------------------------------------------ probes
    static String clean(Exception e) {
        String m = e.getClass().getSimpleName() + ": " + e.getMessage();
        // Never leak the phone's own IP in a shared report.
        m = m.replaceAll("from /[0-9a-fA-F:.]+ \\(port [0-9]+\\)", "from local");
        m = m.replaceAll("/[0-9]{1,3}(\\.[0-9]{1,3}){3}:[0-9]+", "/host");
        return m;
    }

    static JSONObject entry(boolean ok, long ms) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", ok); o.put("ms", ms);
        return o;
    }

    static JSONObject probeOnce(String url, int timeoutMs) {
        long start = System.currentTimeMillis();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "NetStatus-Android/1.0");
            int code = c.getResponseCode();
            JSONObject o = entry(true, System.currentTimeMillis() - start);
            o.put("status", code);
            return o;
        } catch (Exception e) {
            try {
                JSONObject o = entry(false, System.currentTimeMillis() - start);
                o.put("error", clean(e));
                return o;
            } catch (Exception x) { return new JSONObject(); }
        } finally { if (c != null) c.disconnect(); }
    }

    static JSONObject probe(String url) throws Exception {
        JSONObject first = probeOnce(url, 6000);
        if (first.optBoolean("ok")) { first.put("attempts", 1); return first; }
        URL u = new URL(url);
        String favicon = u.getProtocol() + "://" + u.getHost() +
                (u.getPort() > 0 ? ":" + u.getPort() : "") + "/favicon.ico";
        JSONObject second = probeOnce(favicon, 4000);
        second.put("attempts", 2);
        second.put("first_error", first.optString("error"));
        if (second.optBoolean("ok")) second.put("via", "favicon");
        return second;
    }

    static String httpText(String url, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeoutMs); c.setReadTimeout(timeoutMs);
        c.setRequestProperty("User-Agent", "NetStatus-Android/1.0");
        c.setRequestProperty("Accept", "application/dns-json");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                c.getInputStream(), StandardCharsets.UTF_8))) {
            StringBuilder b = new StringBuilder(); String line;
            while ((line = r.readLine()) != null) b.append(line).append('\n');
            return b.toString();
        } finally { c.disconnect(); }
    }

    static JSONObject doh(String server, String name) {
        long start = System.currentTimeMillis();
        try {
            JSONObject j = new JSONObject(httpText(
                    server + "?name=" + name + "&type=A", 6000));
            JSONObject o = entry(j.optInt("Status", -1) == 0,
                    System.currentTimeMillis() - start);
            o.put("status", j.optInt("Status", -1));
            o.put("answers", j.optJSONArray("Answer") == null ? 0
                    : j.optJSONArray("Answer").length());
            return o;
        } catch (Exception e) {
            try {
                JSONObject o = entry(false, System.currentTimeMillis() - start);
                o.put("error", clean(e));
                return o;
            } catch (Exception x) { return new JSONObject(); }
        }
    }

    static byte[] dnsPacket(String name, int qtype) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int id = new SecureRandom().nextInt(65536);
        b.write(id >> 8); b.write(id & 0xff);
        b.write(0x01); b.write(0x00);
        b.write(0); b.write(1); b.write(0); b.write(0);
        b.write(0); b.write(0); b.write(0); b.write(0);
        for (String part : name.split("\\.")) {
            b.write(part.length());
            b.write(part.getBytes(StandardCharsets.US_ASCII));
        }
        b.write(0);
        b.write(qtype >> 8); b.write(qtype & 0xff);
        b.write(0); b.write(1);
        return b.toByteArray();
    }

    static JSONObject udpDns(String server, String name, int qtype) {
        long start = System.currentTimeMillis();
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(4000);
            byte[] q = dnsPacket(name, qtype);
            s.send(new DatagramPacket(q, q.length,
                    InetAddress.getByName(server), 53));
            byte[] buf = new byte[4096];
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            s.receive(p);
            int rcode = buf[3] & 0x0f;
            int answers = ((buf[6] & 0xff) << 8) | (buf[7] & 0xff);
            JSONObject o = entry(rcode == 0, System.currentTimeMillis() - start);
            o.put("rcode", rcode); o.put("answers", answers); o.put("size", p.getLength());
            return o;
        } catch (Exception e) {
            try {
                JSONObject o = entry(false, System.currentTimeMillis() - start);
                o.put("error", clean(e));
                return o;
            } catch (Exception x) { return new JSONObject(); }
        }
    }

    static JSONObject tcp(String host, int port, int timeoutMs) {
        long start = System.currentTimeMillis();
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return entry(true, System.currentTimeMillis() - start);
        } catch (Exception e) {
            try {
                JSONObject o = entry(false, System.currentTimeMillis() - start);
                o.put("error", clean(e));
                return o;
            } catch (Exception x) { return new JSONObject(); }
        }
    }

    static JSONObject tls(String ip, int port, String sni) {
        long start = System.currentTimeMillis();
        try {
            SSLSocket s = (SSLSocket) SSLSocketFactory.getDefault()
                    .createSocket();
            s.connect(new InetSocketAddress(ip, port), 5000);
            s.setSoTimeout(5000);
            SSLParameters p = s.getSSLParameters();
            p.setServerNames(Collections.singletonList(new SNIHostName(sni)));
            s.setSSLParameters(p);
            s.startHandshake();
            String proto = s.getSession().getProtocol();
            s.close();
            JSONObject o = entry(true, System.currentTimeMillis() - start);
            o.put("tls", proto);
            return o;
        } catch (Exception e) {
            try {
                JSONObject o = entry(false, System.currentTimeMillis() - start);
                o.put("error", clean(e));
                return o;
            } catch (Exception x) { return new JSONObject(); }
        }
    }

    static JSONObject dnsSystem(String host) {
        long start = System.currentTimeMillis();
        try {
            InetAddress[] all = InetAddress.getAllByName(host);
            JSONObject o = entry(all.length > 0, System.currentTimeMillis() - start);
            o.put("answers", all.length);
            boolean poisoned = false;
            for (InetAddress a : all)
                if (a.getHostAddress().startsWith("10.10.34.")) poisoned = true;
            o.put("poisoned", poisoned);
            return o;
        } catch (Exception e) {
            try {
                JSONObject o = entry(false, System.currentTimeMillis() - start);
                o.put("error", clean(e));
                return o;
            } catch (Exception x) { return new JSONObject(); }
        }
    }

    static JSONObject ntp() {
        long start = System.currentTimeMillis();
        try (DatagramSocket s = new DatagramSocket()) {
            s.setSoTimeout(4000);
            byte[] buf = new byte[48];
            buf[0] = 0x1b;
            s.send(new DatagramPacket(buf, buf.length,
                    InetAddress.getByName("216.239.35.0"), 123));
            DatagramPacket p = new DatagramPacket(new byte[48], 48);
            s.receive(p);
            return entry(true, System.currentTimeMillis() - start);
        } catch (Exception e) {
            try {
                JSONObject o = entry(false, System.currentTimeMillis() - start);
                o.put("error", clean(e));
                return o;
            } catch (Exception x) { return new JSONObject(); }
        }
    }

    JSONObject networkInfo() {
        JSONObject o = new JSONObject();
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities cap = n == null ? null : cm.getNetworkCapabilities(n);
            String transport = "none";
            if (cap != null) {
                if (cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) transport = "vpn";
                else if (cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) transport = "wifi";
                else if (cap.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) transport = "cellular";
                else if (cap.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) transport = "ethernet";
                o.put("metered", !cap.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
                o.put("validated", cap.hasCapability(
                        NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            }
            o.put("transport", transport);
            TelephonyManager tm = (TelephonyManager)
                    getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null) o.put("carrier", tm.getNetworkOperatorName());
        } catch (Exception ignored) { }
        return o;
    }

    interface Job { JSONObject run() throws Exception; }

    Future<JSONObject> submit(ExecutorService pool, LinearLayout g, String name,
                              Job job, String[] extraHolder) {
        TextView res = row(g, name);
        return pool.submit(() -> {
            JSONObject r;
            try { r = job.run(); }
            catch (Exception e) {
                r = entry(false, 0);
                r.put("error", clean(e));
            }
            setRes(res, r, extraHolder == null ? null : extraHolder[0]);
            return r;
        });
    }

    void runAll() {
        runBtn.setEnabled(false);
        runBtn.setText("در حال تست…");
        copyBtn.setEnabled(false); shareBtn.setEnabled(false);
        groupsBox.removeAllViews();
        problemsView.setText(""); methodsView.setText(""); detailsView.setText("");
        headline.setText("در حال بررسی شبکه…");
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        done.set(0);
        new Thread(() -> {
            try { runTests(); }
            catch (Exception e) {
                runOnUiThread(() -> {
                    headline.setText("تست کامل نشد: " + e.getMessage());
                    runBtn.setEnabled(true); runBtn.setText("تست دوباره");
                });
            }
        }).start();
    }

    void runTests() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(10);
        JSONObject checks = new JSONObject();
        JSONObject https = new JSONObject();
        checks.put("https", https);
        checks.put("network", networkInfo());

        String[][][] siteGroups = {
            {{"domestic", "سایت‌های داخلی"},
             {"آپارات", "https://www.aparat.com/"},
             {"دیجی‌کالا", "https://www.digikala.com/"},
             {"دیوار", "https://divar.ir/"}},
            {{"open", "سایت‌های خارجیِ باز"},
             {"Example", "https://example.com/"},
             {"ویکی‌پدیا", "https://www.wikipedia.org/"},
             {"گیت‌هاب", "https://github.com/"},
             {"گوگل", "https://www.google.com/"}},
            {{"filtered", "سایت‌های معمولاً فیلترشده"},
             {"یوتیوب", "https://www.youtube.com/"},
             {"X (توییتر)", "https://x.com/"},
             {"اینستاگرام", "https://www.instagram.com/"},
             {"تلگرام", "https://telegram.org/"},
             {"فیسبوک", "https://www.facebook.com/"}},
            {{"tools", "سایت ابزارهای دور زدن"},
             {"تور", "https://www.torproject.org/"},
             {"پل‌های تور", "https://bridges.torproject.org/"},
             {"سایفون", "https://psiphon.ca/"},
             {"Lantern", "https://lantern.io/"}},
        };
        // 16 sites + 5 dns-system + 4 udp-dns + 1 hijack + 2 doh + 3 dot
        // + 6 sni + 11 ports + trace/captive/ntp/ipv6/quality = 53
        total = 55;

        for (String[][] g : siteGroups) {
            LinearLayout box = group(g[0][1]);
            JSONObject entries = new JSONObject();
            https.put(g[0][0], entries);
            List<Future<JSONObject>> futs = new ArrayList<>();
            List<String> urls = new ArrayList<>();
            for (int i = 1; i < g.length; i++) {
                final String url = g[i][1];
                urls.add(url);
                futs.add(submit(pool, box, g[i][0], () -> probe(url), null));
            }
            for (int i = 0; i < futs.size(); i++)
                entries.put(urls.get(i), futs.get(i).get());
        }

        LinearLayout dnsBox = group("DNS سیستمی (رزولوشن دامنه)");
        JSONObject dnsSys = new JSONObject();
        checks.put("dns_system", dnsSys);
        String[] dnsHosts = {"aparat.com", "wikipedia.org", "youtube.com",
                "x.com", "instagram.com"};
        List<Future<JSONObject>> df = new ArrayList<>();
        for (String h : dnsHosts)
            df.add(submit(pool, dnsBox, h, () -> dnsSystem(h), null));
        for (int i = 0; i < dnsHosts.length; i++)
            dnsSys.put(dnsHosts[i], df.get(i).get());

        LinearLayout udpBox = group("DNS مستقیم روی UDP پورت ۵۳ (تونل DNS)");
        JSONObject dnsDirect = new JSONObject();
        checks.put("dns_direct", dnsDirect);
        String[] resolvers = {"1.1.1.1", "8.8.8.8", "9.9.9.9", "208.67.222.222"};
        List<Future<JSONObject>> uf = new ArrayList<>();
        for (String s : resolvers) {
            uf.add(submit(pool, udpBox, "رزولور " + s, () -> {
                JSONObject r = udpDns(s, "example.com", 1);
                JSONObject txt = udpDns(s, "example.com", 16);
                r.put("txt_ok", txt.optBoolean("ok"));
                return r;
            }, null));
        }
        for (int i = 0; i < resolvers.length; i++)
            dnsDirect.put(resolvers[i], uf.get(i).get());
        String fake = "nabz-nonexistent-" +
                (100000 + new SecureRandom().nextInt(900000)) + ".example.com";
        TextView hijackRes = row(udpBox, "دامنه‌ی ناموجود (نباید جواب بده)");
        JSONObject hijack = udpDns("1.1.1.1", fake, 1);
        boolean hijackSuspected = hijack.optBoolean("ok") &&
                hijack.optInt("answers") > 0;
        hijack.put("suspected", hijackSuspected);
        checks.put("dns_hijack", hijack);
        runOnUiThread(() -> {
            hijackRes.setText(hijackSuspected ? "⚠️ جواب گرفت" : "✅ جواب نگرفت");
            hijackRes.setTextColor(hijackSuspected ? RED : GREEN);
            progress.setProgress(Math.round(100f * done.incrementAndGet() / total));
        });

        LinearLayout secureBox = group("DNS امن (DoH و DoT)");
        JSONObject dohObj = new JSONObject(), dotObj = new JSONObject();
        checks.put("doh", dohObj); checks.put("dot", dotObj);
        Future<JSONObject> dohCf = submit(pool, secureBox, "DoH کلودفلر",
                () -> doh("https://cloudflare-dns.com/dns-query", "example.com"), null);
        Future<JSONObject> dohG = submit(pool, secureBox, "DoH گوگل",
                () -> doh("https://dns.google/resolve", "example.com"), null);
        Future<JSONObject> dotCf = submit(pool, secureBox, "DoT کلودفلر",
                () -> tls("1.1.1.1", 853, "cloudflare-dns.com"), null);
        Future<JSONObject> dotG = submit(pool, secureBox, "DoT گوگل",
                () -> tls("8.8.8.8", 853, "dns.google"), null);
        Future<JSONObject> dotQ = submit(pool, secureBox, "DoT کواد۹",
                () -> tls("9.9.9.9", 853, "dns.quad9.net"), null);
        dohObj.put("cloudflare", dohCf.get()); dohObj.put("google", dohG.get());
        dotObj.put("cloudflare", dotCf.get()); dotObj.put("google", dotG.get());
        dotObj.put("quad9", dotQ.get());

        LinearLayout sniBox = group("فیلتر SNI (یک آی‌پی، اسم‌های مختلف)");
        JSONObject sni = new JSONObject();
        checks.put("sni", sni);
        String[] sniNames = {"www.google.com", "www.wikipedia.org",
                "github.com", "cloudflare-dns.com",
                "www.youtube.com", "x.com", "www.instagram.com", "telegram.org"};
        List<Future<JSONObject>> sf = new ArrayList<>();
        for (String n : sniNames)
            sf.add(submit(pool, sniBox, n, () -> tls("1.1.1.1", 443, n), null));
        for (int i = 0; i < sniNames.length; i++)
            sni.put(sniNames[i], sf.get(i).get());

        LinearLayout portBox = group("پورت‌ها و سرورهای تلگرام");
        JSONObject ports = new JSONObject();
        checks.put("ports", ports);
        String[][] portTargets = {
            {"1.1.1.1", "443"}, {"1.1.1.1", "80"}, {"1.1.1.1", "853"},
            {"1.1.1.1", "8443"}, {"1.1.1.1", "2053"}, {"1.1.1.1", "2083"},
            {"1.1.1.1", "2096"}, {"8.8.8.8", "53"},
            {"149.154.167.51", "443"}, {"91.108.56.100", "443"},
            {"91.108.4.100", "443"}};
        List<Future<JSONObject>> pf = new ArrayList<>();
        for (String[] t : portTargets) {
            final String host = t[0]; final int port = Integer.parseInt(t[1]);
            String label = host.startsWith("149.") || host.startsWith("91.")
                    ? "تلگرام " + host + ":" + fa(port)
                    : host + ":" + fa(port);
            pf.add(submit(pool, portBox, label, () -> tcp(host, port, 5000), null));
        }
        for (int i = 0; i < portTargets.length; i++)
            ports.put(portTargets[i][0] + ":" + portTargets[i][1], pf.get(i).get());

        LinearLayout exitBox = group("خروجی و کیفیت");
        String[] traceExtra = {""};
        Future<JSONObject> traceF = submit(pool, exitBox, "موقعیت خروجی و WARP",
                () -> {
                    JSONObject o = new JSONObject();
                    try {
                        String text = httpText(
                                "https://www.cloudflare.com/cdn-cgi/trace", 6000);
                        String loc = null, warp = null;
                        for (String line : text.split("\n")) {
                            if (line.startsWith("loc=")) loc = line.substring(4).trim();
                            if (line.startsWith("warp=")) warp = line.substring(5).trim();
                        }
                        o.put("ok", true);
                        o.put("loc", loc == null ? JSONObject.NULL : loc);
                        o.put("warp", warp == null ? JSONObject.NULL : warp);
                        traceExtra[0] = "خروجی: " + loc +
                                ("on".equals(warp) ? " · WARP روشن" : "");
                    } catch (Exception e) {
                        o.put("ok", false);
                        o.put("loc", JSONObject.NULL); o.put("warp", JSONObject.NULL);
                    }
                    return o;
                }, traceExtra);
        Future<JSONObject> captiveF = submit(pool, exitBox, "کپتیو پورتال",
                () -> probeOnce("https://www.google.com/generate_204", 5000), null);
        Future<JSONObject> ntpF = submit(pool, exitBox, "NTP روی UDP پورت ۱۲۳",
                MainActivity::ntp, null);
        Future<JSONObject> v6F = submit(pool, exitBox, "IPv6",
                () -> tcp("2606:4700:4700::1111", 443, 5000), null);
        String[] qualityExtra = {""};
        Future<JSONObject> qualityF = submit(pool, exitBox, "تأخیر و سرعت",
                () -> quality(qualityExtra), qualityExtra);
        checks.put("trace", traceF.get());
        checks.put("captive", captiveF.get());
        checks.put("ntp_udp", ntpF.get());
        checks.put("ipv6", v6F.get());
        checks.put("quality", qualityF.get());
        pool.shutdown();

        JSONObject verdict = classify(checks);
        payload = new JSONObject();
        payload.put("tool", "NetStatus");
        payload.put("version", "android-1.0.1");
        payload.put("platform", "Android " + android.os.Build.VERSION.RELEASE +
                " " + android.os.Build.MODEL);
        payload.put("time", new java.text.SimpleDateFormat(
                "yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(new java.util.Date()));
        payload.put("operator", operatorInput.getText().toString().trim());
        payload.put("city", cityInput.getText().toString().trim());
        payload.put("verdict", verdict);
        payload.put("checks", checks);
        reportText = buildReport(payload);

        runOnUiThread(() -> {
            headline.setText("پله‌ی شبکه: " + fa(verdict.optInt("rung")) +
                    " از ۵ — " + verdict.optString("title") +
                    " | امتیاز اتصال: " + fa(verdict.optInt("score")) + " از ۱۰۰");
            StringBuilder pb = new StringBuilder("\nمشکل‌ها و نتیجه‌گیری:\n");
            JSONArray problems = verdict.optJSONArray("problems");
            for (int i = 0; problems != null && i < problems.length(); i++)
                pb.append("• ").append(problems.optString(i)).append('\n');
            problemsView.setText(pb.toString());
            String[] icons = {"🔴", "🟠", "🟡", "🟢"};
            StringBuilder mb = new StringBuilder("\nشانس هر راه:\n");
            JSONArray methods = verdict.optJSONArray("methods");
            for (int i = 0; methods != null && i < methods.length(); i++) {
                JSONObject m = methods.optJSONObject(i);
                mb.append(icons[m.optInt("level")]).append(' ')
                        .append(m.optString("method")).append(": ")
                        .append(m.optString("verdict")).append(" — ")
                        .append(m.optString("why")).append('\n');
            }
            methodsView.setText(mb.toString());
            try { detailsView.setText("\n" + checks.toString(2)); }
            catch (Exception ignored) { }
            progress.setProgress(100);
            runBtn.setEnabled(true); runBtn.setText("تست دوباره");
            copyBtn.setEnabled(true); shareBtn.setEnabled(true);
        });
    }

    JSONObject quality(String[] extra) throws Exception {
        List<Long> samples = new ArrayList<>();
        int loss = 0;
        for (int i = 0; i < 5; i++) {
            JSONObject r = tcp("1.1.1.1", 443, 4000);
            if (r.optBoolean("ok")) samples.add(r.optLong("ms")); else loss++;
        }
        Collections.sort(samples);
        JSONObject o = new JSONObject();
        Long median = samples.isEmpty() ? null : samples.get(samples.size() / 2);
        Long jitter = samples.size() > 1
                ? samples.get(samples.size() - 1) - samples.get(0) : null;
        o.put("ok", median != null);
        o.put("ms", median == null ? JSONObject.NULL : median);
        o.put("median_ms", median == null ? JSONObject.NULL : median);
        o.put("jitter_ms", jitter == null ? JSONObject.NULL : jitter);
        o.put("loss", loss + "/5");
        Double down = null, up = null;
        try {
            long t = System.currentTimeMillis();
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://speed.cloudflare.com/__down?bytes=200000").openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            int n = 0; byte[] buf = new byte[16384];
            try (InputStream in = c.getInputStream()) {
                int r; while ((r = in.read(buf)) > 0) n += r;
            }
            double sec = (System.currentTimeMillis() - t) / 1000.0;
            if (sec > 0) down = Math.round(n * 8 / sec / 1e5) / 10.0;
            c.disconnect();
        } catch (Exception ignored) { }
        try {
            long t = System.currentTimeMillis();
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "https://speed.cloudflare.com/__up").openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(8000);
            c.setDoOutput(true); c.setRequestMethod("POST");
            try (OutputStream out = c.getOutputStream()) {
                out.write(new byte[100000]);
            }
            c.getResponseCode();
            double sec = (System.currentTimeMillis() - t) / 1000.0;
            if (sec > 0) up = Math.round(100000 * 8 / sec / 1e5) / 10.0;
            c.disconnect();
        } catch (Exception ignored) { }
        o.put("download_mbps", down == null ? JSONObject.NULL : down);
        o.put("upload_mbps", up == null ? JSONObject.NULL : up);
        extra[0] = "نوسان " + fa(jitter == null ? "-" : jitter) +
                " · گم‌شدن " + fa(loss + "/5") +
                (down != null ? " · دانلود " + fa(down) + " مگابیت" : "") +
                (up != null ? " · آپلود " + fa(up) + " مگابیت" : "");
        return o;
    }

    static double frac(JSONObject entries) {
        if (entries == null || entries.length() == 0) return 0;
        int ok = 0;
        java.util.Iterator<String> it = entries.keys();
        while (it.hasNext()) {
            JSONObject e = entries.optJSONObject(it.next());
            if (e != null && e.optBoolean("ok")) ok++;
        }
        return (double) ok / entries.length();
    }

    static JSONObject classify(JSONObject c) throws Exception {
        JSONObject https = c.optJSONObject("https");
        double domestic = frac(https.optJSONObject("domestic"));
        double open = frac(https.optJSONObject("open"));
        double filtered = frac(https.optJSONObject("filtered"));
        double tools = frac(https.optJSONObject("tools"));
        double dnsDirect = frac(c.optJSONObject("dns_direct"));
        boolean txt = false;
        JSONObject dd = c.optJSONObject("dns_direct");
        java.util.Iterator<String> it = dd.keys();
        while (it.hasNext()) {
            JSONObject e = dd.optJSONObject(it.next());
            if (e != null && e.optBoolean("txt_ok")) txt = true;
        }
        double doh = frac(c.optJSONObject("doh"));
        double dot = frac(c.optJSONObject("dot"));
        JSONObject sni = c.optJSONObject("sni");
        boolean sniControl = false;
        for (String n : new String[]{"www.google.com", "www.wikipedia.org",
                "github.com"}) {
            JSONObject e = sni.optJSONObject(n);
            if (e != null && e.optBoolean("ok")) sniControl = true;
        }
        List<String> blockedSni = new ArrayList<>();
        for (String n : new String[]{"www.youtube.com", "x.com",
                "www.instagram.com", "telegram.org"}) {
            JSONObject e = sni.optJSONObject(n);
            if (e == null || !e.optBoolean("ok")) blockedSni.add(n);
        }
        boolean sniFilter = sniControl && !blockedSni.isEmpty();
        JSONObject ports = c.optJSONObject("ports");
        boolean port443 = ports.optJSONObject("1.1.1.1:443") != null &&
                ports.optJSONObject("1.1.1.1:443").optBoolean("ok");
        boolean altPorts = false;
        for (String p : new String[]{"8443", "2053", "2083", "2096"}) {
            JSONObject e = ports.optJSONObject("1.1.1.1:" + p);
            if (e != null && e.optBoolean("ok")) altPorts = true;
        }
        boolean telegramDc = false;
        for (String h : new String[]{"149.154.167.51", "91.108.56.100",
                "91.108.4.100"}) {
            JSONObject e = ports.optJSONObject(h + ":443");
            if (e != null && e.optBoolean("ok")) telegramDc = true;
        }
        JSONObject trace = c.optJSONObject("trace");
        String loc = trace == null || trace.isNull("loc") ? null
                : trace.optString("loc");
        String warp = trace == null || trace.isNull("warp") ? null
                : trace.optString("warp");

        int rung; String title;
        if (domestic == 0 && open == 0 && dnsDirect == 0) {
            rung = 0; title = "خاموشی کامل یا قطعی شبکه‌ی محلی";
        } else if (domestic > 0 && open == 0 && dnsDirect == 0) {
            rung = 1; title = "فقط اینترنت ملی؛ مسیر بین‌المللی بسته‌ست";
        } else if (open == 0 && dnsDirect > 0) {
            rung = 2; title = "فقط DNS به بیرون می‌رسه؛ پله‌ی تونل DNS";
        } else if (open < 0.5) {
            rung = 3; title = "فیلترینگ سنگین؛ فقط چند سرویس بزرگ بازن";
        } else if (filtered == 0) {
            rung = 4; title = "فیلترینگ معمولی؛ سایت‌های باز کار می‌کنن، فیلترشده‌ها نه";
        } else {
            rung = 5; title = "اینترنت باز دیده می‌شه؛ یا فیلتر نیست یا فیلترشکن روشنه";
        }
        int score = (int) Math.round(100 * (0.15 * domestic + 0.30 * open +
                0.20 * filtered + 0.15 * dnsDirect +
                0.10 * Math.max(doh, dot) + 0.10 * tools));

        String[] verdicts = {"کار نمی‌کنه", "شانسش کمه",
                "ممکنه کار کنه", "به‌احتمال زیاد کار می‌کنه"};
        JSONArray methods = new JSONArray();
        addMethod(methods, verdicts, "اتصال مستقیم بدون فیلترشکن",
                filtered > 0.5 ? 3 : filtered > 0 ? 2 : 0,
                filtered > 0 ? "سایت‌های فیلترشده مستقیم باز شدن"
                        : "سایت‌های فیلترشده مستقیم باز نشدن");
        addMethod(methods, verdicts, "DNS امن (DoH و DoT)",
                doh > 0 || dot > 0 ? 3 : 1,
                doh > 0 || dot > 0 ? "DoH یا DoT جواب داد" : "DoH و DoT جواب ندادن");
        addMethod(methods, verdicts, "وارپ Cloudflare (1.1.1.1)",
                "on".equals(warp) ? 3 : trace != null && trace.optBoolean("ok") ? 2 : 0,
                "on".equals(warp) ? "همین الان WARP روشنه"
                        : trace != null && trace.optBoolean("ok")
                        ? "کلودفلر در دسترسه" : "کلودفلر در دسترس نیست");
        addMethod(methods, verdicts, "تور با پل Snowflake و obfs4 و WebTunnel",
                tools > 0.5 ? 3 : open > 0 ? 2 : 0,
                tools > 0.5 ? "سایت تور و پل‌ها بازن"
                        : open > 0 ? "بخشی از اینترنت بازه" : "مسیر وب به بیرون بسته‌ست");
        addMethod(methods, verdicts, "سایفون و Lantern و BeePass",
                tools > 0.5 ? 3 : open > 0.25 ? 2 : 1,
                tools > 0.5 ? "سایت سایفون و Lantern بازن"
                        : "اپ‌ها به سرور خودشون وصل می‌شن، نه سایت‌شون");
        addMethod(methods, verdicts, "سرور شخصی Reality و XHTTP روی پورت ۴۴۳",
                port443 ? 3 : open > 0 ? 2 : 0,
                port443 ? "پورت ۴۴۳ بازه" + (sniFilter
                        ? " ولی فیلتر SNI دیده شد؛ Reality و uTLS لازم دارید" : "")
                        : "پورت ۴۴۳ به بیرون بسته‌ست");
        addMethod(methods, verdicts, "کانفیگ پشت کلودفلر و پورت‌های جایگزین",
                altPorts ? 3 : open > 0 ? 2 : 0,
                altPorts ? "کلودفلر و پورت‌های جایگزینش بازن"
                        : "پورت جایگزینی جواب نداد");
        addMethod(methods, verdicts,
                "تونل DNS (dnstt و SlipNet و MasterDnsVPN و VayDNS)",
                dnsDirect > 0.5 && txt ? 3 : dnsDirect > 0 ? 2 : 0,
                dnsDirect > 0.5 && txt
                        ? "رزولور خارجی روی UDP پورت ۵۳ جواب داد و TXT هم رد شد"
                        : dnsDirect > 0 ? "بعضی رزولورهای خارجی جواب دادن"
                        : "هیچ رزولور خارجی روی UDP پورت ۵۳ جواب نداد");
        addMethod(methods, verdicts, "پروکسی تلگرام (MTProto)",
                telegramDc ? 3 : open > 0 ? 2 : 0,
                telegramDc ? "سرورهای تلگرام مستقیم در دسترسن"
                        : "سرورهای تلگرام مستقیم وصل نشدن");
        addMethod(methods, verdicts, "پیام آفلاین و مش (bitchat و Briar و Bridgefy)",
                2, "به اینترنت نیاز نداره؛ به آدم نزدیک با همون اپ نیاز داره");
        addMethod(methods, verdicts, "ماهواره (Starlink)", 1,
                "تنها راه خاموشی کامله، ولی بسته و در ایران پرریسک و بدون مجوزه");

        JSONArray problems = new JSONArray();
        JSONObject net = c.optJSONObject("network");
        if (net != null && "vpn".equals(net.optString("transport")))
            problems.put("VPN روی گوشی روشنه؛ این نتیجه مال خروجی VPN ـه، نه شبکه‌ی واقعی. خاموشش کن و دوباره تست بگیر.");
        if (loc != null && !"IR".equals(loc))
            problems.put("موقعیت خروجی " + loc + " دیده شد؛ یعنی فیلترشکن یا پروکسی روشنه.");
        if (domestic == 0)
            problems.put("حتی سایت‌های داخلی هم باز نشدن؛ یا شبکه قطعه یا اتصال محلی مشکل داره.");
        if (open == 0 && domestic > 0 && dnsDirect == 0)
            problems.put("مسیر بین‌المللی کاملاً بسته‌ست و فقط اینترنت ملی کار می‌کنه.");
        if (open == 0 && dnsDirect > 0)
            problems.put("وب به بیرون بسته‌ست ولی DNS مستقیم رد می‌شه؛ تونل DNS بهترین شانس توئه.");
        if (open > 0 && open < 0.5)
            problems.put("بیشتر سایت‌های خارجی باز هم بسته‌ان؛ فیلترینگ سنگین یا اختلال بین‌المللی داری.");
        if (filtered == 0 && open >= 0.5)
            problems.put("سایت‌های فیلترشده مستقیم بسته‌ان؛ برای اون‌ها حتماً راه دور زدن لازم داری.");
        if (filtered > 0 && filtered < 1)
            problems.put("بخشی از سایت‌های فیلترشده باز و بخشی بسته‌ان؛ یا فیلتر ناقصه یا خروجی فیلترشکن بعضی مقصدها رو رد نمی‌کنه.");
        if (doh == 0 && dot == 0)
            problems.put("DNS امن (DoH و DoT) بسته‌ست؛ تغییر DNS ساده به‌تنهایی نجاتت نمی‌ده.");
        JSONObject dnsSys = c.optJSONObject("dns_system");
        boolean poisoned = false;
        if (dnsSys != null) {
            java.util.Iterator<String> dit = dnsSys.keys();
            while (dit.hasNext()) {
                JSONObject e = dnsSys.optJSONObject(dit.next());
                if (e != null && e.optBoolean("poisoned")) poisoned = true;
            }
        }
        if (poisoned)
            problems.put("مسمومیت DNS دیده شد؛ دامنه‌های فیلترشده به آی‌پی جعلی 10.10.34.x جواب می‌گیرن و اتصال همون‌جا می‌میره. DNS مستقیم روی UDP این رو دور می‌زنه، ولی فیلتر SNI هنوز سر جاشه.");
        JSONObject hijack = c.optJSONObject("dns_hijack");
        if (hijack != null && hijack.optBoolean("suspected"))
            problems.put("دامنه‌ی ناموجود هم جواب DNS گرفت؛ دست‌کاری DNS مشکوکه.");
        if (dnsDirect == 0)
            problems.put("UDP پورت ۵۳ به رزولور خارجی رد نشد؛ تونل DNS مستقیم کار نمی‌کنه.");
        else if (!txt)
            problems.put("DNS مستقیم رد می‌شه ولی TXT رد نشد؛ تونل DNS کند یا ناقص می‌شه.");
        if (sniFilter)
            problems.put("فیلتر SNI دیده شد؛ به یک آی‌پی با اسم‌های " +
                    String.join(" و ", blockedSni) + " وصل نشد ولی اسم کنترلی وصل شد.");
        if (!sniControl)
            problems.put("تست SNI نامشخصه، چون اسم‌های کنترلی هم وصل نشدن؛ TLS مستقیم به 1.1.1.1 خودش گیر داره.");
        if (!altPorts)
            problems.put("پورت‌های جایگزین کلودفلر جواب ندادن؛ کانفیگ پشت کلودفلر روی پورت فرعی شانس کمی داره.");
        if (!telegramDc)
            problems.put("سرورهای تلگرام مستقیم وصل نشدن؛ پروکسی MTProto مستقیم شانس کمی داره.");
        JSONObject v6 = c.optJSONObject("ipv6");
        if (v6 == null || !v6.optBoolean("ok"))
            problems.put("IPv6 دیده نشد؛ راه جدا از IPv4 نداری.");
        JSONObject q = c.optJSONObject("quality");
        if (q != null && !q.isNull("median_ms") && q.optLong("median_ms") > 400)
            problems.put("تأخیر بالاست (" + fa(q.optLong("median_ms")) +
                    " میلی‌ثانیه)؛ تماس و بازی و ویدیو اذیت می‌کنن.");
        if (q != null && q.optString("loss", "0/5").charAt(0) != '0')
            problems.put("گم‌شدن بسته داری (" + fa(q.optString("loss")) +
                    ")؛ اتصال ناپایداره.");
        if (problems.length() == 0)
            problems.put("مشکل خاصی دیده نشد؛ شبکه باز و سالمه، یا فیلترشکنت داره همه‌چیز رو رد می‌کنه.");

        JSONObject v = new JSONObject();
        v.put("rung", rung); v.put("title", title); v.put("score", score);
        v.put("methods", methods); v.put("problems", problems);
        v.put("exit_loc", loc == null ? JSONObject.NULL : loc);
        v.put("warp", warp == null ? JSONObject.NULL : warp);
        return v;
    }

    static void addMethod(JSONArray methods, String[] verdicts,
                          String method, int level, String why) throws Exception {
        JSONObject m = new JSONObject();
        m.put("method", method); m.put("level", level);
        m.put("verdict", verdicts[level]); m.put("why", why);
        methods.put(m);
    }

    String buildReport(JSONObject p) throws Exception {
        JSONObject v = p.optJSONObject("verdict");
        StringBuilder b = new StringBuilder();
        b.append("گزارش NetStatus اندروید\n");
        b.append("پله‌ی شبکه: ").append(fa(v.optInt("rung"))).append(" از ۵ — ")
                .append(v.optString("title")).append('\n');
        b.append("امتیاز اتصال: ").append(fa(v.optInt("score"))).append(" از ۱۰۰\n");
        b.append("اپراتور: ").append(p.optString("operator").isEmpty()
                ? "-" : p.optString("operator"));
        b.append(" · شهر: ").append(p.optString("city").isEmpty()
                ? "-" : p.optString("city")).append("\n\nمشکل‌ها:\n");
        JSONArray problems = v.optJSONArray("problems");
        for (int i = 0; problems != null && i < problems.length(); i++)
            b.append("- ").append(problems.optString(i)).append('\n');
        b.append("\nشانس هر راه:\n");
        JSONArray methods = v.optJSONArray("methods");
        for (int i = 0; methods != null && i < methods.length(); i++) {
            JSONObject m = methods.optJSONObject(i);
            b.append("- ").append(m.optString("method")).append(": ")
                    .append(m.optString("verdict")).append(" (")
                    .append(m.optString("why")).append(")\n");
        }
        b.append("\nJSON کامل:\n").append(p.toString(2));
        return b.toString();
    }
}
