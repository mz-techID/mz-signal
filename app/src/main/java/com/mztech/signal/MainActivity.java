package com.mztech.signal;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.CellSignalStrength;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * MZ Signal by MZ TECHNOLOGY.
 * WebView UI (assets/index.html) + native bridge "MZ" that reads Wi-Fi / SIM / signal data
 * and runs a speed test that is bound to the chosen network (Wi-Fi or mobile data).
 */
public class MainActivity extends Activity {

    static final String CF = "https://speed.cloudflare.com";
    static final int INV = Integer.MAX_VALUE; // CellInfo.UNAVAILABLE

    WebView web;
    final Handler ui = new Handler(Looper.getMainLooper());
    volatile boolean scanning = false;
    volatile boolean cancelled = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        web.setBackgroundColor(0xFF0B1F4D);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith("http")) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u))); } catch (Exception ignored) { }
                    return true;
                }
                return false;
            }
        });
        web.addJavascriptInterface(new Bridge(), "MZ");
        setContentView(web);
        web.loadUrl("file:///android_asset/index.html");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] p, int[] res) {
        js("window.onPerms&&window.onPerms()");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) js("window.onResumeApp&&window.onResumeApp()");
    }

    void js(final String code) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    boolean has(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    static void put(JSONObject o, String k, Object v) {
        try { o.put(k, v == null ? JSONObject.NULL : v); } catch (Exception ignored) { }
    }

    static void putI(JSONObject o, String k, int v) {
        if (v != INV && v != Integer.MIN_VALUE) put(o, k, v);
    }

    static String str(CharSequence c) {
        return c == null ? "" : c.toString();
    }

    // ---------------------------------------------------------------- JS bridge
    public class Bridge {
        @JavascriptInterface
        public String info() { return collect().toString(); }

        @JavascriptInterface
        public void askPerms() {
            ui.post(() -> requestPermissions(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.READ_PHONE_STATE}, 1));
        }

        @JavascriptInterface
        public void openLocation() {
            ui.post(() -> { try { startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); } catch (Exception ignored) { } });
        }

        @JavascriptInterface
        public void openAppSettings() {
            ui.post(() -> { try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) { } });
        }

        @JavascriptInterface
        public String version() { return "1.0"; }

        @JavascriptInterface
        public void scan(final String mode) {
            if (scanning) return;
            scanning = true;
            cancelled = false;
            new Thread(() -> {
                try { runScan(mode); }
                catch (Throwable t) { js("window.onScanError(" + JSONObject.quote(String.valueOf(t.getMessage())) + ")"); }
                finally { scanning = false; }
            }).start();
        }

        @JavascriptInterface
        public void cancel() { cancelled = true; }
    }

    // ---------------------------------------------------------------- device info
    JSONObject collect() {
        JSONObject o = new JSONObject();
        boolean loc = has(Manifest.permission.ACCESS_FINE_LOCATION);
        boolean ph = has(Manifest.permission.READ_PHONE_STATE);
        put(o, "permLoc", loc);
        put(o, "permPhone", ph);
        put(o, "sdk", Build.VERSION.SDK_INT);
        put(o, "model", Build.MANUFACTURER + " " + Build.MODEL);
        try {
            LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            put(o, "locOn", Build.VERSION.SDK_INT >= 28 ? lm.isLocationEnabled() : Boolean.TRUE);
            if (loc) {
                Location best = null;
                for (String p : lm.getProviders(true)) {
                    Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                }
                if (best != null) {
                    JSONObject g = new JSONObject();
                    put(g, "lat", best.getLatitude());
                    put(g, "lon", best.getLongitude());
                    put(g, "acc", Math.round(best.getAccuracy()));
                    put(g, "age", (System.currentTimeMillis() - best.getTime()) / 1000);
                    put(o, "geo", g);
                }
            }
        } catch (Throwable ignored) { }
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network an = cm.getActiveNetwork();
            NetworkCapabilities nc = an == null ? null : cm.getNetworkCapabilities(an);
            String conn = "none";
            if (nc != null) {
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) conn = "wifi";
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) conn = "cellular";
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) conn = "ethernet";
                else if (nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) conn = "vpn";
                put(o, "vpn", nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
                put(o, "validated", nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            }
            put(o, "conn", conn);
            boolean anyVpn = false;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities c = cm.getNetworkCapabilities(n);
                if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) anyVpn = true;
            }
            put(o, "vpnAny", anyVpn);
        } catch (Throwable ignored) { }
        try { put(o, "wifi", wifi()); } catch (Throwable t) { put(o, "wifiErr", String.valueOf(t)); }
        try { put(o, "sims", sims(ph)); } catch (Throwable t) { put(o, "simErr", String.valueOf(t)); }
        try { put(o, "cell", cell(loc, ph)); } catch (Throwable t) { put(o, "cellErr", String.valueOf(t)); }
        return o;
    }

    JSONObject wifi() {
        JSONObject w = new JSONObject();
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        put(w, "enabled", wm.isWifiEnabled());
        WifiInfo wi = wm.getConnectionInfo();
        boolean connected = wi != null && wi.getSupplicantState() == SupplicantState.COMPLETED;
        put(w, "connected", connected);
        if (!connected) return w;
        String ssid = wi.getSSID();
        if (ssid != null) {
            if (ssid.startsWith("\"") && ssid.endsWith("\"") && ssid.length() >= 2) ssid = ssid.substring(1, ssid.length() - 1);
            if (ssid.equals("<unknown ssid>") || ssid.isEmpty()) ssid = null;
        }
        put(w, "ssid", ssid);
        put(w, "rssi", wi.getRssi());
        int f = wi.getFrequency();
        put(w, "freq", f);
        put(w, "band", f >= 5925 ? "6 GHz" : f >= 4900 ? "5 GHz" : f > 0 ? "2.4 GHz" : "");
        int ch = 0;
        if (f >= 2412 && f <= 2472) ch = (f - 2407) / 5;
        else if (f == 2484) ch = 14;
        else if (f >= 5000 && f < 5925) ch = (f - 5000) / 5;
        else if (f >= 5955) ch = (f - 5950) / 5;
        put(w, "channel", ch);
        put(w, "link", wi.getLinkSpeed());
        if (Build.VERSION.SDK_INT >= 29) {
            put(w, "tx", wi.getTxLinkSpeedMbps());
            put(w, "rx", wi.getRxLinkSpeedMbps());
        }
        if (Build.VERSION.SDK_INT >= 30) put(w, "std", wi.getWifiStandard());
        return w;
    }

    int dataSubId() {
        try { return SubscriptionManager.getDefaultDataSubscriptionId(); } catch (Throwable t) { return -1; }
    }

    TelephonyManager dataTm() {
        TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        int sub = dataSubId();
        if (sub >= 0) {
            try { return tm.createForSubscriptionId(sub); } catch (Throwable ignored) { }
        }
        return tm;
    }

    JSONArray sims(boolean ph) {
        JSONArray a = new JSONArray();
        TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
        int dataSub = dataSubId();
        if (ph) {
            SubscriptionManager sm = (SubscriptionManager) getSystemService(TELEPHONY_SUBSCRIPTION_SERVICE);
            List<SubscriptionInfo> l = sm.getActiveSubscriptionInfoList();
            if (l != null) for (SubscriptionInfo si : l) {
                JSONObject j = new JSONObject();
                put(j, "slot", si.getSimSlotIndex() + 1);
                put(j, "carrier", str(si.getCarrierName()));
                put(j, "display", str(si.getDisplayName()));
                if (Build.VERSION.SDK_INT >= 29) {
                    put(j, "mcc", si.getMccString());
                    put(j, "mnc", si.getMncString());
                }
                put(j, "data", si.getSubscriptionId() == dataSub);
                try {
                    TelephonyManager t2 = tm.createForSubscriptionId(si.getSubscriptionId());
                    put(j, "net", str(t2.getNetworkOperatorName()));
                    put(j, "simop", str(t2.getSimOperatorName()));
                    put(j, "roaming", t2.isNetworkRoaming());
                } catch (Throwable ignored) { }
                a.put(j);
            }
        }
        if (a.length() == 0 && tm.getSimState() == TelephonyManager.SIM_STATE_READY) {
            JSONObject j = new JSONObject();
            put(j, "slot", 1);
            put(j, "carrier", tm.getSimOperatorName());
            put(j, "net", tm.getNetworkOperatorName());
            String op = tm.getSimOperator();
            if (op != null && op.length() >= 5) { put(j, "mcc", op.substring(0, 3)); put(j, "mnc", op.substring(3)); }
            put(j, "data", true);
            put(j, "partial", true);
            a.put(j);
        }
        return a;
    }

    static String rat(int t) {
        switch (t) {
            case 20: return "5G";
            case 13: case 19: return "4G";
            case 3: case 8: case 9: case 10: case 15: case 17: case 5: case 6: case 12: return "3G";
            case 1: case 2: case 4: case 7: case 11: case 16: return "2G";
            case 18: return "Wi-Fi Calling";
            default: return "";
        }
    }

    JSONObject cell(boolean loc, boolean ph) {
        JSONObject c = new JSONObject();
        TelephonyManager tm = dataTm();
        if (ph) {
            try { put(c, "rat", rat(tm.getDataNetworkType())); } catch (Throwable ignored) { }
        }
        put(c, "op", str(tm.getNetworkOperatorName()));
        if (Build.VERSION.SDK_INT >= 29) {
            SignalStrength ss = tm.getSignalStrength();
            if (ss != null) {
                put(c, "level", ss.getLevel());
                for (CellSignalStrength cs : ss.getCellSignalStrengths()) {
                    if (cs instanceof CellSignalStrengthNr) {
                        CellSignalStrengthNr n = (CellSignalStrengthNr) cs;
                        putI(c, "nrRsrp", n.getSsRsrp());
                        putI(c, "nrRsrq", n.getSsRsrq());
                        putI(c, "nrSinr", n.getSsSinr());
                    } else if (cs instanceof CellSignalStrengthLte) {
                        CellSignalStrengthLte l = (CellSignalStrengthLte) cs;
                        putI(c, "rsrp", l.getRsrp());
                        putI(c, "rsrq", l.getRsrq());
                        putI(c, "sinr", l.getRssnr());
                        putI(c, "rssi", l.getRssi());
                    } else if (cs instanceof CellSignalStrengthWcdma || cs instanceof CellSignalStrengthGsm) {
                        putI(c, "dbm", cs.getDbm());
                    }
                }
            }
        }
        if (loc) {
            List<CellInfo> l = null;
            try { l = tm.getAllCellInfo(); } catch (Throwable ignored) { }
            if (l != null) for (CellInfo ci : l) {
                if (!ci.isRegistered()) continue;
                if (ci instanceof CellInfoLte) {
                    CellIdentityLte id = ((CellInfoLte) ci).getCellIdentity();
                    putI(c, "pci", id.getPci());
                    putI(c, "tac", id.getTac());
                    putI(c, "ci", id.getCi());
                    putI(c, "earfcn", id.getEarfcn());
                    if (Build.VERSION.SDK_INT >= 30) {
                        int[] bands = id.getBands();
                        if (bands != null && bands.length > 0) put(c, "band", bands[0]);
                    }
                    if (!c.has("rsrp")) {
                        CellSignalStrengthLte s = ((CellInfoLte) ci).getCellSignalStrength();
                        putI(c, "rsrp", s.getRsrp());
                        putI(c, "rsrq", s.getRsrq());
                        putI(c, "sinr", s.getRssnr());
                    }
                    if (!c.has("rat") || "".equals(c.optString("rat"))) put(c, "rat", "4G");
                    break;
                } else if (Build.VERSION.SDK_INT >= 29 && ci instanceof CellInfoNr) {
                    CellIdentityNr id = (CellIdentityNr) ((CellInfoNr) ci).getCellIdentity();
                    putI(c, "pci", id.getPci());
                    putI(c, "tac", id.getTac());
                    put(c, "nrarfcn", id.getNrarfcn());
                    if (!c.has("rat") || "".equals(c.optString("rat"))) put(c, "rat", "5G");
                    break;
                } else if (ci instanceof CellInfoWcdma) {
                    if (!c.has("dbm")) putI(c, "dbm", ((CellInfoWcdma) ci).getCellSignalStrength().getDbm());
                    if (!c.has("rat") || "".equals(c.optString("rat"))) put(c, "rat", "3G");
                    break;
                } else if (ci instanceof CellInfoGsm) {
                    if (!c.has("dbm")) putI(c, "dbm", ((CellInfoGsm) ci).getCellSignalStrength().getDbm());
                    if (!c.has("rat") || "".equals(c.optString("rat"))) put(c, "rat", "2G");
                    break;
                }
            }
        }
        if (c.has("nrRsrp") && "4G".equals(c.optString("rat"))) put(c, "rat", "5G NSA");
        return c;
    }

    // ---------------------------------------------------------------- speed test
    void progress(String stage, int pct, String k, double v) {
        JSONObject o = new JSONObject();
        put(o, "stage", stage);
        put(o, "p", pct);
        if (k != null) put(o, k, Math.round(v * 10) / 10.0);
        js("window.onScanProgress(" + o + ")");
    }

    ConnectivityManager.NetworkCallback cb;

    Network bind(String mode) throws Exception {
        final ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        int tr = "wifi".equals(mode) ? NetworkCapabilities.TRANSPORT_WIFI : NetworkCapabilities.TRANSPORT_CELLULAR;
        NetworkRequest req = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addTransportType(tr).build();
        final CountDownLatch latch = new CountDownLatch(1);
        final Network[] out = new Network[1];
        cb = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network n) { out[0] = n; latch.countDown(); }
        };
        cm.requestNetwork(req, cb);
        latch.await(15, TimeUnit.SECONDS);
        return out[0];
    }

    void unbind() {
        try {
            if (cb != null) ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(cb);
        } catch (Throwable ignored) { }
        cb = null;
    }

    HttpURLConnection open(Network n, String u) throws Exception {
        HttpURLConnection h = (HttpURLConnection) n.openConnection(new URL(u));
        h.setConnectTimeout(8000);
        h.setReadTimeout(10000);
        h.setUseCaches(false);
        h.setRequestProperty("Cache-Control", "no-store");
        h.setRequestProperty("User-Agent", "MZSignal/1.0");
        return h;
    }

    String get(Network n, String u) throws Exception {
        HttpURLConnection h = open(n, u);
        try (InputStream in = h.getInputStream()) {
            byte[] b = new byte[8192];
            StringBuilder sb = new StringBuilder();
            int r;
            while ((r = in.read(b)) > 0) sb.append(new String(b, 0, r, "UTF-8"));
            return sb.toString();
        }
    }

    static double median(List<Double> a) {
        if (a.isEmpty()) return -1;
        List<Double> s = new ArrayList<>(a);
        Collections.sort(s);
        int m = s.size() / 2;
        return s.size() % 2 == 1 ? s.get(m) : (s.get(m - 1) + s.get(m)) / 2;
    }

    static double cv(List<Double> a) {
        if (a.size() < 2) return -1;
        double m = 0;
        for (double v : a) m += v;
        m /= a.size();
        if (m <= 0) return -1;
        double v2 = 0;
        for (double v : a) v2 += (v - m) * (v - m);
        return Math.sqrt(v2 / a.size()) / m;
    }

    void runScan(String mode) throws Exception {
        final JSONObject res = new JSONObject();
        put(res, "mode", mode);
        put(res, "t", System.currentTimeMillis());
        put(res, "before", collect());

        progress("Mengunci koneksi ke " + ("wifi".equals(mode) ? "Wi-Fi" : "data seluler") + "…", 2, null, 0);
        final Network net = bind(mode);
        if (net == null) {
            unbind();
            js("window.onScanError(" + JSONObject.quote("wifi".equals(mode)
                    ? "Wi-Fi tidak tersambung ke internet. Sambungkan Wi-Fi lalu coba lagi."
                    : "Data seluler tidak bisa dipakai. Pastikan data seluler aktif dan kuota tersedia.") + ")");
            return;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkCapabilities nc = cm.getNetworkCapabilities(net);
            put(res, "boundWifi", nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
            put(res, "boundCell", nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR));

            // signal sampler during the scan
            final List<Double> sig = Collections.synchronizedList(new ArrayList<>());
            final AtomicBoolean sampling = new AtomicBoolean(true);
            final boolean isWifi = "wifi".equals(mode);
            Thread sampler = new Thread(() -> {
                while (sampling.get()) {
                    try {
                        if (isWifi) {
                            JSONObject w = wifi();
                            if (w.has("rssi")) sig.add(w.getDouble("rssi"));
                        } else {
                            JSONObject c = cell(has(Manifest.permission.ACCESS_FINE_LOCATION), has(Manifest.permission.READ_PHONE_STATE));
                            if (c.has("rsrp")) sig.add(c.getDouble("rsrp"));
                            else if (c.has("nrRsrp")) sig.add(c.getDouble("nrRsrp"));
                            else if (c.has("dbm")) sig.add(c.getDouble("dbm"));
                        }
                        Thread.sleep(1000);
                    } catch (Throwable ignored) { }
                }
            });
            sampler.start();

            // 1. ISP / server info
            progress("Mengenali provider internet…", 5, null, 0);
            try { put(res, "meta", new JSONObject(get(net, CF + "/meta"))); }
            catch (Throwable t) {
                try {
                    JSONObject m = new JSONObject();
                    for (String line : get(net, CF + "/cdn-cgi/trace").split("\n")) {
                        int i = line.indexOf('=');
                        if (i > 0) put(m, line.substring(0, i), line.substring(i + 1));
                    }
                    put(res, "meta", m);
                } catch (Throwable ignored) { }
            }

            // 2. ping
            List<Double> pings = new ArrayList<>();
            int n = 12, fail = 0;
            for (int i = 0; i < n && !cancelled; i++) {
                long s = System.nanoTime();
                try {
                    HttpURLConnection h = open(net, CF + "/__down?bytes=0");
                    h.setConnectTimeout(3000);
                    h.setReadTimeout(3000);
                    h.getResponseCode();
                    try (InputStream in = h.getInputStream()) { while (in.read() >= 0) { } }
                    if (i > 0) pings.add((System.nanoTime() - s) / 1e6);
                } catch (Throwable t) { fail++; }
                progress("1/3 Mengukur ping & kestabilan…", 8 + i * 2, "ping", pings.isEmpty() ? 0 : median(pings));
                Thread.sleep(120);
            }
            double ping = median(pings);
            double jit = 0;
            for (int i = 1; i < pings.size(); i++) jit += Math.abs(pings.get(i) - pings.get(i - 1));
            jit = pings.size() > 1 ? jit / (pings.size() - 1) : -1;
            put(res, "ping", ping < 0 ? null : (Object) Math.round(ping));
            put(res, "jit", jit < 0 ? null : (Object) Math.round(jit));
            put(res, "loss", fail);
            put(res, "n", n);
            put(res, "pingOk", pings.size());
            if (pings.isEmpty()) {
                sampling.set(false);
                js("window.onScanError(" + JSONObject.quote("Tidak ada koneksi internet lewat " + (isWifi ? "Wi-Fi" : "data seluler") + " ini.") + ")");
                return;
            }

            // 3. download
            final long limit = 9_000_000_000L, warm = 1_500_000_000L, cap = 60_000_000L;
            final AtomicLong bytes = new AtomicLong();
            final AtomicBoolean stop = new AtomicBoolean(false);
            List<Thread> ws = new ArrayList<>();
            for (int k = 0; k < 4; k++) {
                Thread t = new Thread(() -> {
                    byte[] buf = new byte[65536];
                    while (!stop.get()) {
                        try {
                            HttpURLConnection h = open(net, CF + "/__down?bytes=25000000");
                            try (InputStream in = h.getInputStream()) {
                                int r;
                                while (!stop.get() && (r = in.read(buf)) > 0) bytes.addAndGet(r);
                            }
                            h.disconnect();
                        } catch (Throwable e) {
                            if (!stop.get()) try { Thread.sleep(200); } catch (Throwable ignored) { }
                        }
                    }
                });
                t.start();
                ws.add(t);
            }
            long st = System.nanoTime(), t1 = 0, b1 = 0, lt = 0, lb = 0;
            List<Double> dls = new ArrayList<>();
            while (!cancelled) {
                Thread.sleep(250);
                long now = System.nanoTime(), el = now - st, b = bytes.get();
                if (el > warm && t1 == 0) { t1 = now; b1 = b; lt = now; lb = b; }
                if (t1 > 0 && now - lt >= 480_000_000L) { dls.add((b - lb) * 8 / ((now - lt) / 1e9) / 1e6); lt = now; lb = b; }
                double cur = t1 > 0 && now > t1 ? (b - b1) * 8 / ((now - t1) / 1e9) / 1e6 : b * 8 / (el / 1e9) / 1e6;
                progress("2/3 Mengukur kecepatan download…", 32 + (int) (Math.min(1, el / (double) limit) * 33), "dl", cur);
                if (el > limit || b > cap) break;
            }
            stop.set(true);
            long end = System.nanoTime(), btot = bytes.get();
            double dl = t1 > 0 && end - t1 > 800_000_000L ? (btot - b1) * 8 / ((end - t1) / 1e9) / 1e6 : btot * 8 / ((end - st) / 1e9) / 1e6;
            put(res, "dl", Math.round(dl * 10) / 10.0);
            put(res, "dlCv", cv(dls));
            put(res, "dlN", dls.size());
            put(res, "dlMB", Math.round((btot - b1) / 1e5) / 10.0);
            put(res, "dlTotMB", Math.round(btot / 1e5) / 10.0);
            for (Thread t : ws) t.join(3000);

            // 4. upload
            final byte[] rnd = new byte[4_000_000];
            new Random().nextBytes(rnd);
            final double pingS = Math.max(0, ping) / 1000.0;
            final long ust = System.nanoTime();
            final AtomicLong upTot = new AtomicLong();
            final AtomicBoolean ustop = new AtomicBoolean(false);
            final List<Double> rates = Collections.synchronizedList(new ArrayList<>());
            final double[] thrRate = new double[3];
            List<Thread> us = new ArrayList<>();
            for (int k = 0; k < 3; k++) {
                final int idx = k;
                Thread t = new Thread(() -> {
                    int size = 250_000;
                    long firstEnd = 0, cnt = 0;
                    while (!ustop.get() && System.nanoTime() - ust < 9_000_000_000L && upTot.get() < 30_000_000L) {
                        try {
                            long s = System.nanoTime();
                            HttpURLConnection h = open(net, CF + "/__up");
                            h.setDoOutput(true);
                            h.setRequestMethod("POST");
                            h.setRequestProperty("Content-Type", "application/octet-stream");
                            h.setFixedLengthStreamingMode(size);
                            try (OutputStream os = h.getOutputStream()) {
                                int left = size;
                                while (left > 0 && !ustop.get()) {
                                    int w = Math.min(left, rnd.length);
                                    os.write(rnd, 0, w);
                                    left -= w;
                                }
                            }
                            h.getResponseCode();
                            try (InputStream in = h.getInputStream()) { while (in.read() >= 0) { } }
                            long e = System.nanoTime();
                            upTot.addAndGet(size);
                            double net_s = Math.max((e - s) / 1e9 - pingS, (e - s) / 1e9 * 0.35);
                            double r = size * 8 / net_s / 1e6;
                            if (firstEnd == 0) { firstEnd = e; thrRate[idx] = r; }
                            else {
                                cnt += size;
                                thrRate[idx] = cnt * 8 / ((e - firstEnd) / 1e9) / 1e6;
                                rates.add(r);
                            }
                            size = (int) Math.max(250_000, Math.min(8_000_000, r * 1e6 / 8 * 1.0));
                        } catch (Throwable e) {
                            if (!ustop.get()) try { Thread.sleep(200); } catch (Throwable ignored) { }
                        }
                    }
                });
                t.start();
                us.add(t);
            }
            while (!cancelled) {
                Thread.sleep(300);
                long el = System.nanoTime() - ust;
                double cur = thrRate[0] + thrRate[1] + thrRate[2];
                progress("3/3 Mengukur kecepatan upload…", 66 + (int) (Math.min(1, el / 9e9) * 30), "ul", cur);
                boolean alive = false;
                for (Thread t : us) alive |= t.isAlive();
                if (!alive || el > 12_000_000_000L) break;
            }
            ustop.set(true);
            double ul = thrRate[0] + thrRate[1] + thrRate[2];
            put(res, "ul", ul > 0 ? (Object) (Math.round(ul * 10) / 10.0) : null);
            put(res, "ulCv", cv(rates));
            put(res, "ulN", rates.size());
            put(res, "ulMB", Math.round(upTot.get() / 1e5) / 10.0);

            sampling.set(false);
            List<Double> sg = new ArrayList<>(sig);
            if (!sg.isEmpty()) {
                double mn = 999, mx = -999, sum = 0;
                for (double v : sg) { mn = Math.min(mn, v); mx = Math.max(mx, v); sum += v; }
                put(res, "sigAvg", Math.round(sum / sg.size()));
                put(res, "sigMin", Math.round(mn));
                put(res, "sigMax", Math.round(mx));
                put(res, "sigN", sg.size());
            }
            put(res, "after", collect());
            put(res, "cancelled", cancelled);
            js("window.onScanDone(" + res + ")");
        } finally {
            unbind();
        }
    }
}
