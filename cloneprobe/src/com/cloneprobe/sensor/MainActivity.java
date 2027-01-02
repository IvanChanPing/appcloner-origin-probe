package com.cloneprobe.sensor;

import android.Manifest;
import android.accounts.Account;
import android.accounts.AccountManager;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentProvider;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;
import android.content.pm.Signature;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.camera2.CameraManager;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.ProxyInfo;
import android.net.Uri;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.CallLog;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.provider.Telephony;
import android.telephony.TelephonyManager;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ValueCallback;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Clone Probe main activity and report collector.
 *
 * What it is: one diagnostic target APK whose job is to be cloned by App
 * Cloner with all options enabled and to report, from inside the clone, what
 * the App Cloner engine changed. On launch it starts loopback HTTP/WebView/SOCKS
 * test proxies, waits 1.5 s for window focus, snapshots identity, package,
 * signing, APK entries, permissions, components/meta-data, Build and system
 * properties, device identifiers, locale/time/display/window flags, Android
 * settings, connectivity/VPN/proxy, HTTP and WebView probes, location, sensors,
 * battery, storage, privacy-gated content access, clipboard, notifications,
 * root/emulator/developer/proxy/VPN/package-visibility detection, root and
 * configured-broadcast logs, then writes the JSON report to app files, the
 * external files dir, MediaStore Downloads (cloneprobe-report-<pkg>.json),
 * logcat chunks (tag CLONEPROBE PART i/n), and POSTs it to the box collector
 * /imelog/cloneprobe. The UI shows the live app label/package, icon, summary
 * and a Refresh button that repeats collection.
 *
 * UI mapping (all TextViews/ImageView are programmatic, no XML layout):
 *  - probe_title: bold 22sp top text, the effective app label plus package.
 *  - probe_icon: 96dp square icon below title, the PackageManager app icon
 *    (icon replacement/tint/sepia options change it; PNG hash is reported).
 *  - probe_status: grey status line updated after each report ("Report written
 *    <time> pkg=<pkg> bytes=<n>").
 *  - probe_summary: monospace small preview of report sections.
 *  - probe_refresh: full-width button "Refresh report" that triggers collection.
 *
 * Boundaries: all probes are wrapped so one failure never aborts the report.
 * The activity never requests permissions itself; granted state comes from the
 * clone/manifest/App Cloner permission options. Network probes use short
 * timeouts. The report intentionally contains no credentials beyond the fixed
 * test proxy credentials supplied in all-options.json.
 */
public class MainActivity extends Activity {
    interface Probe<T> { T get() throws Exception; }

    private TextView titleView;
    private TextView statusView;
    private TextView summaryView;
    private ImageView iconView;
    private volatile boolean collecting = false;
    private final List<String> dynamicBc = Collections.synchronizedList(new ArrayList<String>());
    private BroadcastReceiver dynReceiver;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LocalProxies.start();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        titleView = new TextView(this);
        titleView.setTextSize(22);
        titleView.setText("");
        root.addView(titleView);

        iconView = new ImageView(this);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(96), dp(96));
        ilp.topMargin = dp(8);
        root.addView(iconView, ilp);

        statusView = new TextView(this);
        statusView.setTextSize(13);
        statusView.setText("Collecting...");
        statusView.setPadding(0, dp(8), 0, dp(8));
        root.addView(statusView);

        summaryView = new TextView(this);
        summaryView.setTextSize(11);
        summaryView.setTypeface(android.graphics.Typeface.MONOSPACE);
        root.addView(summaryView);

        Button refresh = new Button(this);
        refresh.setText("Refresh report");
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { collectAsync(); }
        });
        root.addView(refresh);

        ScrollView sv = new ScrollView(this);
        sv.addView(root);
        setContentView(sv);

        dynReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String line = System.currentTimeMillis() + " DYN action=" + (intent == null ? "null" : intent.getAction())
                        + " extras=" + (intent == null ? "null" : intent.getExtras());
                dynamicBc.add(line);
                Log.i("CLONEPROBE", line);
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction("com.cloneprobe.START_BC");
        f.addAction("com.cloneprobe.PAUSE_BC");
        f.addAction("com.cloneprobe.RESUME_BC");
        f.addAction("com.cloneprobe.EXIT_BC");
        registerReceiver(dynReceiver, f);

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            public void run() { collectAsync(); }
        }, 1500);
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(dynReceiver); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void collectAsync() {
        if (collecting) return;
        collecting = true;
        new Thread(new Runnable() {
            public void run() {
                try {
                    JSONObject root = buildReport();
                    publish(root);
                } catch (Throwable t) {
                    Log.e("CLONEPROBE", "collect failed", t);
                } finally {
                    collecting = false;
                }
            }
        }).start();
    }

    private void publish(JSONObject root) {
        try {
            final String pretty = root.toString(1);
            final String compact = root.toString();
            String pkg = "";
            try { pkg = getPackageName(); } catch (Throwable ignored) {}
            writeReportFiles(pretty, pkg);
            int chunk = 2500;
            int n = (compact.length() + chunk - 1) / chunk;
            for (int i = 0; i < n; i++) {
                Log.i("CLONEPROBE", "PART " + (i + 1) + "/" + n + " "
                        + compact.substring(i * chunk, Math.min(compact.length(), (i + 1) * chunk)));
            }
            Log.i("CLONEPROBE", "REPORT_BYTES " + compact.length());
            try {
                String res = postReport(compact);
                Log.i("CLONEPROBE", "UPLOAD " + res);
            } catch (Throwable t) {
                Log.e("CLONEPROBE", "UPLOAD failed", t);
            }
            final String prev = compact.length() > 1600 ? compact.substring(0, 1600) : compact;
            final String pkgFinal = pkg;
            final int lenFinal = compact.length();
            runOnUiThread(new Runnable() {
                public void run() {
                    statusView.setText("Report written " + new Date() + "\npkg=" + pkgFinal
                            + " bytes=" + lenFinal);
                    summaryView.setText(prev);
                }
            });
        } catch (Throwable t) {
            Log.e("CLONEPROBE", "publish failed", t);
        }
    }

    private void writeReportFiles(String json, String pkg) {
        try {
            writeFile(new File(getFilesDir(), "cloneprobe-report.json"), json);
        } catch (Throwable t) {
            Log.e("CLONEPROBE", "internal write failed", t);
        }
        try {
            File ext = getExternalFilesDir(null);
            if (ext != null) {
                ext.mkdirs();
                writeFile(new File(ext, "cloneprobe-report.json"), json);
            }
        } catch (Throwable t) {
            Log.e("CLONEPROBE", "external write failed", t);
        }
        try {
            String name = "cloneprobe-report-" + sanitize(pkg) + ".json";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri != null) {
                    OutputStream os = getContentResolver().openOutputStream(uri);
                    if (os != null) {
                        os.write(json.getBytes("UTF-8"));
                        os.close();
                    }
                }
            } else {
                File d = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), name);
                d.getParentFile().mkdirs();
                writeFile(d, json);
            }
        } catch (Throwable t) {
            Log.e("CLONEPROBE", "mediastore write failed", t);
        }
    }

    private String postReport(String json) throws Exception {
        byte[] data = json.getBytes("UTF-8");
        HttpURLConnection conn = (HttpURLConnection) new URL(
                "https://204-168-163-118.sslip.io/imelog/cloneprobe").openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("X-Device", Build.MODEL);
            conn.setFixedLengthStreamingMode(data.length);
            OutputStream os = conn.getOutputStream();
            os.write(data);
            os.close();
            int code = conn.getResponseCode();
            return "status=" + code;
        } finally {
            conn.disconnect();
        }
    }

    private static void writeFile(File f, String body) throws IOException {
        FileOutputStream fo = new FileOutputStream(f);
        try {
            fo.write(body.getBytes("UTF-8"));
        } finally {
            fo.close();
        }
    }

    private static String sanitize(String s) {
        return s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    // ---------------- report ----------------

    private JSONObject buildReport() throws Exception {
        JSONObject root = new JSONObject();
        root.put("probe", "cloneprobe");
        root.put("schema", 1);
        root.put("collectedAt", System.currentTimeMillis());
        root.put("collectedAtText", new Date().toString());
        root.put("componentClass", MainActivity.class.getName());
        root.put("identity", identity());
        root.put("build", buildInfo());
        root.put("deviceIds", deviceIds());
        root.put("localeTimeDisplay", localeTimeDisplay());
        root.put("settings", settingsInfo());
        root.put("network", networkInfo());
        root.put("proxyServers", proxyInfo());
        root.put("location", locationInfo());
        root.put("sensors", sensorsInfo());
        root.put("battery", batteryInfo());
        root.put("storage", storageInfo());
        root.put("privacy", privacyInfo());
        root.put("webview", webviewInfo());
        root.put("broadcasts", broadcastsInfo());
        return root;
    }

    static Object val(Probe<?> p) {
        try {
            Object v = p.get();
            return v == null ? JSONObject.NULL : v;
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage();
        }
    }

    static void put(JSONObject o, String k, Probe<?> p) {
        try {
            o.put(k, val(p));
        } catch (Throwable ignored) {
        }
    }

    private static String sha256Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static String sha256File(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    static String prop(String key) {
        try {
            Class<?> c = Class.forName("android.os.SystemProperties");
            Method m = c.getMethod("get", String.class);
            Object v = m.invoke(null, key);
            return v == null ? null : v.toString();
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage();
        }
    }

    private static JSONObject bundleToJson(Bundle b) throws Exception {
        JSONObject o = new JSONObject();
        if (b == null) return o;
        for (String k : b.keySet()) o.put(k, String.valueOf(b.get(k)));
        return o;
    }

    private static Bitmap drawableToBitmap(Drawable d) {
        if (d instanceof BitmapDrawable) return ((BitmapDrawable) d).getBitmap();
        int w = Math.max(1, d.getIntrinsicWidth());
        int h = Math.max(1, d.getIntrinsicHeight());
        if (w > 256) w = 256;
        if (h > 256) h = 256;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return bmp;
    }

    private JSONObject identity() throws Exception {
        final JSONObject o = new JSONObject();
        final PackageManager pm = getPackageManager();
        final String pkg = getPackageName();
        final ApplicationInfo ai = getApplicationInfo();
        put(o, "packageName", () -> pkg);
        put(o, "originalPackage", () -> "com.cloneprobe.sensor");
        put(o, "label", () -> String.valueOf(ai.loadLabel(pm)));
        put(o, "nonLocalizedLabel", () -> ai.nonLocalizedLabel == null ? null : ai.nonLocalizedLabel.toString());
        put(o, "versionName", () -> pm.getPackageInfo(pkg, 0).versionName);
        put(o, "versionCode", () -> {
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : (long) pi.versionCode;
        });
        put(o, "firstInstallTime", () -> pm.getPackageInfo(pkg, 0).firstInstallTime);
        put(o, "lastUpdateTime", () -> pm.getPackageInfo(pkg, 0).lastUpdateTime);
        put(o, "uid", () -> android.os.Process.myUid());
        put(o, "pid", () -> android.os.Process.myPid());
        put(o, "processName", () -> {
            if (Build.VERSION.SDK_INT >= 28) return Application.getProcessName();
            ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
            int my = android.os.Process.myPid();
            for (ActivityManager.RunningAppProcessInfo r : am.getRunningAppProcesses()) {
                if (r.pid == my) return r.processName;
            }
            return null;
        });
        put(o, "applicationInfoProcessName", () -> ai.processName);
        put(o, "sourceDir", () -> ai.sourceDir);
        put(o, "publicSourceDir", () -> ai.publicSourceDir);
        put(o, "dataDir", () -> ai.dataDir);
        put(o, "filesDir", () -> getFilesDir().getAbsolutePath());
        put(o, "cacheDir", () -> getCacheDir().getAbsolutePath());
        put(o, "codeCacheDir", () -> getCodeCacheDir().getAbsolutePath());
        put(o, "externalFilesDir", () -> {
            File f = getExternalFilesDir(null);
            return f == null ? null : f.getAbsolutePath();
        });
        put(o, "externalCacheDir", () -> {
            File f = getExternalCacheDir();
            return f == null ? null : f.getAbsolutePath();
        });
        put(o, "nativeLibraryDir", () -> ai.nativeLibraryDir);
        put(o, "targetSdk", () -> ai.targetSdkVersion);
        put(o, "minSdk", () -> ai.minSdkVersion);
        put(o, "taskAffinity", () -> ai.taskAffinity);
        put(o, "theme", () -> ai.theme);
        put(o, "className", () -> ai.className);
        put(o, "sharedUserId", () -> pm.getPackageInfo(pkg, 0).sharedUserId);
        put(o, "appFlagsHex", () -> Integer.toHexString(ai.flags));
        put(o, "allowBackupFlag", () -> (ai.flags & ApplicationInfo.FLAG_ALLOW_BACKUP) != 0);
        put(o, "debuggableFlag", () -> (ai.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);
        put(o, "largeHeapFlag", () -> (ai.flags & ApplicationInfo.FLAG_LARGE_HEAP) != 0);
        put(o, "metaData", () -> bundleToJson(ai.metaData));

        put(o, "requestedPermissions", () -> {
            String[] rp = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS).requestedPermissions;
            return rp == null ? new JSONArray() : new JSONArray(Arrays.asList(rp));
        });
        put(o, "permissionsGranted", () -> {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            JSONObject m = new JSONObject();
            if (pi.requestedPermissions != null) {
                for (String p : pi.requestedPermissions) {
                    boolean g;
                    try { g = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }
                    catch (Throwable t) { g = pm.checkPermission(p, pkg) == PackageManager.PERMISSION_GRANTED; }
                    m.put(p, g);
                }
            }
            return m;
        });
        put(o, "declaredPermissions", () -> {
            PackageInfo pi = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
            JSONArray a = new JSONArray();
            if (pi.permissions != null) {
                for (android.content.pm.PermissionInfo p : pi.permissions) a.put(p.name);
            }
            return a;
        });

        put(o, "components", () -> {
            int flags = PackageManager.GET_ACTIVITIES | PackageManager.GET_SERVICES
                    | PackageManager.GET_RECEIVERS | PackageManager.GET_PROVIDERS
                    | PackageManager.GET_META_DATA;
            PackageInfo pi = pm.getPackageInfo(pkg, flags);
            JSONObject c = new JSONObject();
            JSONArray acts = new JSONArray();
            if (pi.activities != null) {
                for (ActivityInfo a : pi.activities) {
                    acts.put(a.name + "|exported=" + a.exported + "|permission=" + a.permission
                            + "|process=" + a.processName + "|label=" + (a.loadLabel(pm)));
                }
            }
            c.put("activities", acts);
            JSONArray svcs = new JSONArray();
            if (pi.services != null) {
                for (ServiceInfo s : pi.services) {
                    svcs.put(s.name + "|exported=" + s.exported + "|process=" + s.processName);
                }
            }
            c.put("services", svcs);
            JSONArray recs = new JSONArray();
            if (pi.receivers != null) {
                for (ActivityInfo r : pi.receivers) {
                    recs.put(r.name + "|exported=" + r.exported);
                }
            }
            c.put("receivers", recs);
            JSONArray provs = new JSONArray();
            if (pi.providers != null) {
                for (ProviderInfo p : pi.providers) {
                    provs.put(p.name + "|authorities=" + p.authority + "|exported=" + p.exported
                            + "|process=" + p.processName);
                }
            }
            c.put("providers", provs);
            return c;
        });

        put(o, "launcher", () -> {
            JSONObject l = new JSONObject();
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            l.put("launchIntent", i == null ? null : i.toString());
            JSONArray a = new JSONArray();
            List<android.content.pm.ResolveInfo> ris = pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0);
            for (android.content.pm.ResolveInfo r : ris) a.put(r.activityInfo.name);
            l.put("launcherActivities", a);
            return l;
        });

        put(o, "signers", () -> {
            PackageInfo pi;
            JSONArray a = new JSONArray();
            if (Build.VERSION.SDK_INT >= 28) {
                pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
                if (pi.signingInfo != null) {
                    for (Signature s : pi.signingInfo.getApkContentsSigners()) {
                        a.put(sha256Hex(s.toByteArray()));
                    }
                }
            } else {
                pi = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
                if (pi.signatures != null) {
                    for (Signature s : pi.signatures) a.put(sha256Hex(s.toByteArray()));
                }
            }
            return a;
        });

        final Bitmap iconBmp = drawableToBitmap(pm.getApplicationIcon(pkg));
        put(o, "icon", () -> {
            JSONObject i = new JSONObject();
            i.put("width", iconBmp.getWidth());
            i.put("height", iconBmp.getHeight());
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            iconBmp.compress(Bitmap.CompressFormat.PNG, 100, bo);
            byte[] png = bo.toByteArray();
            i.put("pngBytes", png.length);
            i.put("pngSha256", sha256Hex(png));
            try { writeFile(new File(getFilesDir(), "icon.png"), new String(png, "ISO-8859-1")); } catch (Throwable ignored) {}
            return i;
        });
        runOnUiThread(new Runnable() {
            public void run() {
                try {
                    iconView.setImageBitmap(iconBmp);
                    titleView.setText(String.valueOf(getApplicationInfo().loadLabel(pm))
                            + " [" + pkg + "]");
                    setTitle("Clone Probe");
                } catch (Throwable ignored) {}
            }
        });

        put(o, "apk", () -> {
            JSONObject apk = new JSONObject();
            File src = new File(ai.sourceDir);
            apk.put("size", src.length());
            apk.put("sha256", sha256File(src));
            JSONArray dex = new JSONArray();
            JSONArray libs = new JSONArray();
            int entries = 0;
            int appclonerEntries = 0;
            List<String> assets = new ArrayList<String>();
            ZipFile zf = new ZipFile(src);
            try {
                Enumeration<? extends ZipEntry> en = zf.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    entries++;
                    String n = e.getName();
                    if (n.matches("classes\\d*\\.dex")) dex.put(n + ":" + e.getSize());
                    if (n.startsWith("lib/")) {
                        if (libs.length() < 80) libs.put(n + ":" + e.getSize());
                    }
                    if (n.startsWith("assets/") && n.indexOf('/', 7) < 0) assets.add(n);
                    if (n.startsWith("com/applisto/appcloner/")) appclonerEntries++;
                }
            } finally {
                zf.close();
            }
            apk.put("entries", entries);
            apk.put("dex", dex);
            apk.put("libs", libs);
            apk.put("assetsTop", new JSONArray(assets));
            apk.put("appClonerResourceEntries", appclonerEntries);
            return apk;
        });

        put(o, "assetRootList", () -> {
            String[] a = getAssets().list("");
            return a == null ? new JSONArray() : new JSONArray(Arrays.asList(a));
        });
        return o;
    }

    private JSONObject buildInfo() throws Exception {
        JSONObject o = new JSONObject();
        put(o, "MODEL", () -> Build.MODEL);
        put(o, "MANUFACTURER", () -> Build.MANUFACTURER);
        put(o, "BRAND", () -> Build.BRAND);
        put(o, "DEVICE", () -> Build.DEVICE);
        put(o, "PRODUCT", () -> Build.PRODUCT);
        put(o, "BOARD", () -> Build.BOARD);
        put(o, "HARDWARE", () -> Build.HARDWARE);
        put(o, "SERIAL", () -> Build.SERIAL);
        put(o, "getSerial", () -> Build.VERSION.SDK_INT >= 26 ? Build.getSerial() : Build.SERIAL);
        put(o, "FINGERPRINT", () -> Build.FINGERPRINT);
        put(o, "ID", () -> Build.ID);
        put(o, "DISPLAY", () -> Build.DISPLAY);
        put(o, "BOOTLOADER", () -> Build.BOOTLOADER);
        put(o, "RADIO", () -> Build.RADIO);
        put(o, "getRadioVersion", () -> Build.getRadioVersion());
        put(o, "TAGS", () -> Build.TAGS);
        put(o, "TYPE", () -> Build.TYPE);
        put(o, "USER", () -> Build.USER);
        put(o, "HOST", () -> Build.HOST);
        put(o, "TIME", () -> Build.TIME);
        put(o, "CPU_ABI", () -> Build.CPU_ABI);
        put(o, "CPU_ABI2", () -> Build.CPU_ABI2);
        put(o, "SUPPORTED_ABIS", () -> new JSONArray(Arrays.asList(Build.SUPPORTED_ABIS)));
        put(o, "VERSION_RELEASE", () -> Build.VERSION.RELEASE);
        put(o, "VERSION_SDK_INT", () -> Build.VERSION.SDK_INT);
        put(o, "VERSION_CODENAME", () -> Build.VERSION.CODENAME);
        put(o, "VERSION_INCREMENTAL", () -> Build.VERSION.INCREMENTAL);
        put(o, "VERSION_SECURITY_PATCH", () -> Build.VERSION.SECURITY_PATCH);
        put(o, "VERSION_BASE_OS", () -> Build.VERSION.BASE_OS);
        JSONObject props = new JSONObject();
        String[] keys = {
                "ro.serialno", "ro.boot.serialno", "ro.product.model", "ro.product.manufacturer",
                "ro.product.brand", "ro.product.device", "ro.product.name", "ro.product.board",
                "ro.product.cpu.abi", "ro.build.fingerprint", "ro.build.id", "ro.build.display.id",
                "ro.build.version.release", "ro.build.version.sdk", "ro.build.version.incremental",
                "ro.build.version.security_patch", "ro.build.tags", "ro.build.type", "ro.build.user",
                "ro.build.host", "ro.build.date", "ro.debuggable", "ro.kernel.qemu", "ro.boot.qemu",
                "ro.secure", "ro.adb.secure", "net.hostname", "init.svc.adbd", "persist.sys.locale",
                "persist.sys.timezone", "ro.probe.custom", "gsm.version.baseband",
                "ro.telephony.default_network", "wifi.interface", "ro.product.first_api_level"
        };
        for (String k : keys) props.put(k, String.valueOf(prop(k)));
        o.put("systemProperties", props);
        return o;
    }

    private JSONObject deviceIds() throws Exception {
        JSONObject o = new JSONObject();
        final ContentResolver cr = getContentResolver();
        put(o, "androidId", () -> Settings.Secure.getString(cr, Settings.Secure.ANDROID_ID));
        put(o, "settingAndroidId", () -> Settings.Secure.getString(cr, "android_id"));
        put(o, "buildSerial", () -> Build.VERSION.SDK_INT >= 26 ? Build.getSerial() : Build.SERIAL);
        put(o, "propSerialno", () -> prop("ro.serialno"));
        put(o, "propBootSerialno", () -> prop("ro.boot.serialno"));
        put(o, "telephony", () -> {
            TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            JSONObject t = new JSONObject();
            put(t, "deviceId", () -> tm.getDeviceId());
            put(t, "imei", () -> Build.VERSION.SDK_INT >= 26 ? tm.getImei() : tm.getDeviceId());
            put(t, "meid", () -> Build.VERSION.SDK_INT >= 26 ? tm.getMeid() : tm.getDeviceId());
            put(t, "subscriberId", () -> tm.getSubscriberId());
            put(t, "simSerialNumber", () -> tm.getSimSerialNumber());
            put(t, "simOperator", () -> tm.getSimOperator());
            put(t, "simOperatorName", () -> tm.getSimOperatorName());
            put(t, "simCountryIso", () -> tm.getSimCountryIso());
            put(t, "networkOperator", () -> tm.getNetworkOperator());
            put(t, "networkOperatorName", () -> tm.getNetworkOperatorName());
            put(t, "networkCountryIso", () -> tm.getNetworkCountryIso());
            put(t, "phoneNumber", () -> tm.getLine1Number());
            put(t, "phoneCount", () -> tm.getPhoneCount());
            put(t, "simState", () -> tm.getSimState());
            put(t, "dataState", () -> tm.getDataState());
            put(t, "networkType", () -> tm.getNetworkType());
            put(t, "phoneType", () -> tm.getPhoneType());
            put(t, "isDataEnabled", () -> Build.VERSION.SDK_INT >= 26 ? tm.isDataEnabled() : null);
            return t;
        });
        put(o, "gsfAndroidId", () -> {
            Cursor cur = cr.query(Uri.parse("content://com.google.android.gsf.gservices"), null, null,
                    new String[]{"android_id"}, null);
            if (cur == null) return null;
            try {
                if (!cur.moveToFirst() || cur.getColumnCount() < 2) return null;
                return cur.getString(1);
            } finally {
                cur.close();
            }
        });
        put(o, "advertisingInfo", () -> advertisingInfo());
        return o;
    }

    private String advertisingInfo() throws Exception {
        final Object[] res = new Object[1];
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    Class<?> cl = Class.forName("com.google.android.gms.ads.identifier.AdvertisingIdClient");
                    Object info = cl.getMethod("getAdvertisingIdInfo", Context.class).invoke(null, MainActivity.this);
                    String id = (String) info.getClass().getMethod("getId").invoke(info);
                    boolean lat = (Boolean) info.getClass().getMethod("isLimitAdTrackingEnabled").invoke(info);
                    res[0] = "id=" + id + " limitAdTracking=" + lat;
                } catch (Throwable e) {
                    res[0] = "ERR:" + e.getClass().getSimpleName() + ":" + e.getMessage();
                }
            }
        });
        t.setDaemon(true);
        t.start();
        t.join(3500);
        if (t.isAlive()) return "TIMEOUT";
        return res[0] == null ? "null" : String.valueOf(res[0]);
    }

    private JSONObject localeTimeDisplay() throws Exception {
        JSONObject o = new JSONObject();
        put(o, "locale", () -> Locale.getDefault().toString());
        put(o, "localeLanguage", () -> Locale.getDefault().getLanguage());
        put(o, "localeCountry", () -> Locale.getDefault().getCountry());
        put(o, "localeDisplay", () -> Locale.getDefault().getDisplayName());
        put(o, "localeList", () -> Build.VERSION.SDK_INT >= 24 ? android.os.LocaleList.getDefault().toString() : Locale.getDefault().toString());
        put(o, "configLocale", () -> getResources().getConfiguration().locale.toString());
        put(o, "configLocales", () -> {
            if (Build.VERSION.SDK_INT >= 24) return getResources().getConfiguration().getLocales().toString();
            return getResources().getConfiguration().locale.toString();
        });
        put(o, "language", () -> getResources().getConfiguration().locale.getLanguage());
        put(o, "timeZoneId", () -> TimeZone.getDefault().getID());
        put(o, "timeZoneDisplay", () -> TimeZone.getDefault().getDisplayName());
        put(o, "timeZoneRawOffset", () -> TimeZone.getDefault().getRawOffset());
        put(o, "currentTimeMillis", () -> System.currentTimeMillis());
        put(o, "dateText", () -> new Date().toString());
        put(o, "buildTime", () -> Build.TIME);
        put(o, "elapsedRealtime", () -> SystemClock.elapsedRealtime());
        put(o, "uptimeMillis", () -> SystemClock.uptimeMillis());
        put(o, "display", () -> {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            JSONObject d = new JSONObject();
            d.put("widthPixels", dm.widthPixels);
            d.put("heightPixels", dm.heightPixels);
            d.put("density", dm.density);
            d.put("densityDpi", dm.densityDpi);
            d.put("scaledDensity", dm.scaledDensity);
            d.put("xdpi", dm.xdpi);
            d.put("ydpi", dm.ydpi);
            android.content.res.Configuration c = getResources().getConfiguration();
            d.put("fontScale", c.fontScale);
            d.put("screenWidthDp", c.screenWidthDp);
            d.put("screenHeightDp", c.screenHeightDp);
            d.put("smallestScreenWidthDp", c.smallestScreenWidthDp);
            d.put("orientation", c.orientation);
            d.put("uiMode", c.uiMode);
            WindowManager wm = getWindowManager();
            android.view.Display disp = wm.getDefaultDisplay();
            d.put("refreshRate", disp.getRefreshRate());
            d.put("rotation", disp.getRotation());
            return d;
        });
        put(o, "window", () -> {
            Window w = getWindow();
            WindowManager.LayoutParams lp = w.getAttributes();
            JSONObject j = new JSONObject();
            j.put("requestedOrientation", getRequestedOrientation());
            j.put("flagsHex", Integer.toHexString(lp.flags));
            j.put("FLAG_SECURE", (lp.flags & WindowManager.LayoutParams.FLAG_SECURE) != 0);
            j.put("FLAG_KEEP_SCREEN_ON", (lp.flags & WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0);
            j.put("FLAG_FULLSCREEN", (lp.flags & WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0);
            j.put("FLAG_HARDWARE_ACCELERATED", (lp.flags & WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED) != 0);
            j.put("statusBarColor", w.getStatusBarColor());
            j.put("navigationBarColor", w.getNavigationBarColor());
            j.put("decorSystemUiVisibility", w.getDecorView().getSystemUiVisibility());
            return j;
        });
        return o;
    }

    private JSONObject settingsInfo() throws Exception {
        final ContentResolver cr = getContentResolver();
        JSONObject o = new JSONObject();
        put(o, "secure", () -> {
            JSONObject m = new JSONObject();
            String[] keys = {"android_id", "mock_location", "default_input_method",
                    "enabled_accessibility_services", "accessibility_enabled",
                    "touch_exploration_enabled", "install_non_market_apps"};
            for (String k : keys) {
                try { m.put(k, String.valueOf(Settings.Secure.getString(cr, k))); }
                catch (Throwable t) { m.put(k, "ERR:" + t.getClass().getSimpleName()); }
            }
            return m;
        });
        put(o, "global", () -> {
            JSONObject m = new JSONObject();
            String[] keys = {"adb_enabled", "development_settings_enabled", "http_proxy",
                    "stay_on_while_plugged_in", "airplane_mode_on", "auto_time", "auto_time_zone",
                    "wifi_on", "bluetooth_on", "device_provisioned", "data_roaming",
                    "network_preference", "wifi_scan_always_enabled", "private_dns_mode"};
            for (String k : keys) {
                try { m.put(k, String.valueOf(Settings.Global.getString(cr, k))); }
                catch (Throwable t) { m.put(k, "ERR:" + t.getClass().getSimpleName()); }
            }
            return m;
        });
        put(o, "system", () -> {
            JSONObject m = new JSONObject();
            String[] keys = {"screen_off_timeout", "accelerometer_rotation", "user_rotation",
                    "font_scale", "time_12_24"};
            for (String k : keys) {
                try { m.put(k, String.valueOf(Settings.System.getString(cr, k))); }
                catch (Throwable t) { m.put(k, "ERR:" + t.getClass().getSimpleName()); }
            }
            return m;
        });
        return o;
    }

    private JSONObject networkInfo() throws Exception {
        JSONObject o = new JSONObject();
        final ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        put(o, "activeNetwork", () -> {
            JSONObject j = new JSONObject();
            Network n = cm.getActiveNetwork();
            if (n == null) { j.put("network", "null"); return j; }
            j.put("network", n.toString());
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc != null) {
                j.put("wifi", nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
                j.put("cellular", nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR));
                j.put("ethernet", nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
                j.put("vpn", nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
                j.put("bluetooth", nc.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH));
                j.put("internet", nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
                j.put("validated", nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
                j.put("notVpn", nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN));
                j.put("notRestricted", nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED));
                j.put("notMetered", nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
                j.put("capabilities", nc.toString());
            }
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp != null) {
                j.put("interfaceName", lp.getInterfaceName());
                JSONArray dns = new JSONArray();
                for (InetAddress a : lp.getDnsServers()) dns.put(a.getHostAddress());
                j.put("dnsServers", dns);
                j.put("domains", lp.getDomains());
                ProxyInfo pi = lp.getHttpProxy();
                if (pi != null) {
                    JSONObject p = new JSONObject();
                    p.put("host", pi.getHost());
                    p.put("port", pi.getPort());
                    p.put("exclusionList", pi.getExclusionList());
                    p.put("pacFileUrl", String.valueOf(pi.getPacFileUrl()));
                    j.put("httpProxy", p);
                } else {
                    j.put("httpProxy", null);
                }
            }
            return j;
        });
        put(o, "allNetworks", () -> {
            JSONArray a = new JSONArray();
            Network[] ns = cm.getAllNetworks();
            if (ns != null) {
                for (Network n : ns) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    LinkProperties lp = cm.getLinkProperties(n);
                    a.put(n.toString() + " iface=" + (lp == null ? "null" : lp.getInterfaceName())
                            + " caps=" + (nc == null ? "null" : nc.toString()));
                }
            }
            return a;
        });
        put(o, "interfaces", () -> {
            JSONArray a = new JSONArray();
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                JSONObject j = new JSONObject();
                j.put("name", ni.getName());
                j.put("up", ni.isUp());
                j.put("loopback", ni.isLoopback());
                j.put("mtu", ni.getMTU());
                byte[] hw = ni.getHardwareAddress();
                if (hw != null) {
                    StringBuilder sb = new StringBuilder();
                    for (byte b : hw) sb.append(String.format("%02x:", b & 0xff));
                    j.put("mac", sb.toString());
                }
                JSONArray addrs = new JSONArray();
                Enumeration<InetAddress> ia = ni.getInetAddresses();
                while (ia.hasMoreElements()) addrs.put(ia.nextElement().getHostAddress());
                j.put("addresses", addrs);
                a.put(j);
            }
            return a;
        });
        put(o, "wifi", () -> {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            JSONObject j = new JSONObject();
            j.put("wifiEnabled", wm.isWifiEnabled());
            j.put("wifiState", wm.getWifiState());
            WifiInfo wi = wm.getConnectionInfo();
            if (wi != null) {
                j.put("ssid", wi.getSSID());
                j.put("bssid", wi.getBSSID());
                j.put("macAddress", wi.getMacAddress());
                int ip = wi.getIpAddress();
                j.put("ipAddress", String.format("%d.%d.%d.%d", ip & 0xff, (ip >> 8) & 0xff,
                        (ip >> 16) & 0xff, (ip >> 24) & 0xff));
                j.put("linkSpeed", wi.getLinkSpeed());
                j.put("frequency", wi.getFrequency());
                j.put("rssi", wi.getRssi());
                j.put("networkId", wi.getNetworkId());
            }
            try {
                List<ScanResult> scans = wm.getScanResults();
                JSONArray a = new JSONArray();
                if (scans != null) {
                    for (int i = 0; i < Math.min(scans.size(), 8); i++) {
                        ScanResult r = scans.get(i);
                        a.put(r.SSID + "|" + r.BSSID + "|" + r.level + "|" + r.frequency);
                    }
                    j.put("scanCount", scans.size());
                }
                j.put("scanResults", a);
            } catch (Throwable t) {
                j.put("scanError", "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage());
            }
            try {
                List<WifiConfiguration> cfgs = wm.getConfiguredNetworks();
                JSONArray a = new JSONArray();
                if (cfgs != null) {
                    for (int i = 0; i < Math.min(cfgs.size(), 8); i++) a.put(String.valueOf(cfgs.get(i).SSID));
                    j.put("configuredCount", cfgs.size());
                }
                j.put("configuredSsids", a);
            } catch (Throwable t) {
                j.put("configuredError", "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage());
            }
            return j;
        });
        put(o, "systemProperties", () -> {
            JSONObject p = new JSONObject();
            String[] keys = {"http.proxyHost", "http.proxyPort", "https.proxyHost", "https.proxyPort",
                    "socksProxyHost", "socksProxyPort", "http.nonProxyHosts", "http.agent",
                    "java.net.useSystemProxies"};
            for (String k : keys) p.put(k, String.valueOf(System.getProperty(k)));
            return p;
        });
        put(o, "proxySelector", () -> {
            JSONObject p = new JSONObject();
            ProxySelector ps = ProxySelector.getDefault();
            p.put("selectorClass", ps == null ? null : ps.getClass().getName());
            String[] urls = {"http://example.com/", "https://example.com/"};
            for (String u : urls) {
                JSONArray a = new JSONArray();
                if (ps != null) {
                    for (Proxy pr : ps.select(new URI(u))) {
                        a.put(pr.type() + "|" + String.valueOf(pr.address()));
                    }
                }
                p.put(u, a);
            }
            return p;
        });
        put(o, "httpProbes", () -> {
            JSONObject p = new JSONObject();
            p.put("http_httpbin", httpGet("http://httpbin.org/get"));
            p.put("https_httpbin", httpGet("https://httpbin.org/get"));
            return p;
        });
        return o;
    }

    private static String httpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(6000);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            if (is != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) != -1 && b.size() < 4000) b.write(buf, 0, n);
                is.close();
            }
            String body = new String(b.toByteArray(), "UTF-8");
            if (body.length() > 600) body = body.substring(0, 600);
            return "HTTP " + code + " " + body;
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private JSONObject proxyInfo() throws Exception {
        JSONObject o = new JSONObject();
        o.put("hits", new JSONArray(new ArrayList<String>(LocalProxies.hits)));
        return o;
    }

    private JSONObject locationInfo() throws Exception {
        JSONObject o = new JSONObject();
        final LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        put(o, "providers", () -> new JSONArray(lm.getAllProviders()));
        put(o, "fineGranted", () -> checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED);
        put(o, "coarseGranted", () -> checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED);
        put(o, "lastKnown", () -> {
            JSONObject j = new JSONObject();
            for (String p : lm.getAllProviders()) {
                try {
                    j.put(p + "_enabled", lm.isProviderEnabled(p));
                    Location l = lm.getLastKnownLocation(p);
                    if (l == null) {
                        j.put(p, null);
                    } else {
                        JSONObject loc = new JSONObject();
                        loc.put("provider", l.getProvider());
                        loc.put("latitude", l.getLatitude());
                        loc.put("longitude", l.getLongitude());
                        loc.put("altitude", l.getAltitude());
                        loc.put("accuracy", l.getAccuracy());
                        loc.put("time", l.getTime());
                        loc.put("elapsedNanos", l.getElapsedRealtimeNanos());
                        loc.put("mock", l.isFromMockProvider());
                        j.put(p, loc);
                    }
                } catch (Throwable t) {
                    j.put(p, "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage());
                }
            }
            return j;
        });
        return o;
    }

    private JSONObject sensorsInfo() throws Exception {
        JSONObject o = new JSONObject();
        final SensorManager sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        put(o, "list", () -> {
            List<Sensor> list = sm.getSensorList(Sensor.TYPE_ALL);
            JSONArray a = new JSONArray();
            for (int i = 0; i < Math.min(list.size(), 80); i++) {
                Sensor s = list.get(i);
                a.put(s.getName() + "|type=" + s.getType() + "|vendor=" + s.getVendor()
                        + "|version=" + s.getVersion());
            }
            JSONObject j = new JSONObject();
            j.put("count", list.size());
            j.put("sensors", a);
            return j;
        });
        put(o, "readings", () -> {
            final Map<Integer, float[]> vals = Collections.synchronizedMap(new HashMap<Integer, float[]>());
            SensorEventListener l = new SensorEventListener() {
                public void onSensorChanged(SensorEvent e) {
                    vals.put(e.sensor.getType(), e.values.clone());
                }
                public void onAccuracyChanged(Sensor s, int acc) {}
            };
            int[] types = {Sensor.TYPE_LIGHT, Sensor.TYPE_AMBIENT_TEMPERATURE,
                    Sensor.TYPE_RELATIVE_HUMIDITY, Sensor.TYPE_PRESSURE, Sensor.TYPE_ACCELEROMETER};
            final Handler h = new Handler(Looper.getMainLooper());
            List<Sensor> registered = new ArrayList<Sensor>();
            for (int t : types) {
                Sensor s = sm.getDefaultSensor(t);
                if (s != null) {
                    if (sm.registerListener(l, s, SensorManager.SENSOR_DELAY_UI, h)) registered.add(s);
                }
            }
            try { Thread.sleep(600); } catch (InterruptedException ignored) {}
            for (Sensor s : registered) sm.unregisterListener(l, s);
            JSONObject j = new JSONObject();
            for (Map.Entry<Integer, float[]> e : vals.entrySet()) j.put(String.valueOf(e.getKey()), Arrays.toString(e.getValue()));
            return j;
        });
        return o;
    }

    private JSONObject batteryInfo() throws Exception {
        JSONObject o = new JSONObject();
        IntentFilter f = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent b = registerReceiver(null, f);
        if (b != null) {
            put(o, "level", () -> b.getIntExtra("level", -1));
            put(o, "scale", () -> b.getIntExtra("scale", -1));
            put(o, "temperature", () -> b.getIntExtra("temperature", -1));
            put(o, "voltage", () -> b.getIntExtra("voltage", -1));
            put(o, "health", () -> b.getIntExtra("health", -1));
            put(o, "status", () -> b.getIntExtra("status", -1));
            put(o, "plugged", () -> b.getIntExtra("plugged", -1));
            put(o, "technology", () -> b.getStringExtra("technology"));
        }
        put(o, "properties", () -> {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            JSONObject j = new JSONObject();
            j.put("CAPACITY", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
            j.put("CHARGE_COUNTER", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER));
            j.put("CURRENT_NOW", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW));
            j.put("CURRENT_AVERAGE", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE));
            j.put("ENERGY_COUNTER", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER));
            return j;
        });
        return o;
    }

    private JSONObject storageInfo() throws Exception {
        JSONObject o = new JSONObject();
        put(o, "paths", () -> {
            JSONObject p = new JSONObject();
            p.put("filesDir", getFilesDir().getAbsolutePath());
            p.put("dataDir", getDataDir().getAbsolutePath());
            p.put("cacheDir", getCacheDir().getAbsolutePath());
            File ext = getExternalFilesDir(null);
            p.put("externalFilesDir", ext == null ? null : ext.getAbsolutePath());
            return p;
        });
        put(o, "statfs", () -> {
            JSONObject j = new JSONObject();
            File[] dirs = {getFilesDir(), getExternalFilesDir(null), Environment.getExternalStorageDirectory()};
            String[] names = {"data", "externalFiles", "externalStorage"};
            for (int i = 0; i < dirs.length; i++) {
                if (dirs[i] == null) continue;
                try {
                    StatFs s = new StatFs(dirs[i].getAbsolutePath());
                    JSONObject d = new JSONObject();
                    d.put("path", dirs[i].getAbsolutePath());
                    d.put("totalBytes", s.getTotalBytes());
                    d.put("freeBytes", s.getFreeBytes());
                    d.put("availableBytes", s.getAvailableBytes());
                    j.put(names[i], d);
                } catch (Throwable t) {
                    j.put(names[i], "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage());
                }
            }
            return j;
        });
        put(o, "externalStorageState", () -> Environment.getExternalStorageState());
        put(o, "filesDirListing", () -> new JSONArray(Arrays.asList(getFilesDir().list())));
        put(o, "broadcastsLog", () -> readText(new File(getFilesDir(), "broadcasts.log")));
        return o;
    }

    private static String readText(File f) {
        try {
            if (!f.exists()) return "";
            FileInputStream in = new FileInputStream(f);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) b.write(buf, 0, n);
            in.close();
            String s = new String(b.toByteArray(), "UTF-8");
            return s.length() > 4000 ? s.substring(0, 4000) : s;
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage();
        }
    }

    private static String queryCount(ContentResolver cr, Uri uri) {
        Cursor cur = null;
        try {
            cur = cr.query(uri, null, null, null, null);
            if (cur == null) return "null-cursor";
            return "count=" + cur.getCount();
        } catch (Throwable t) {
            return "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage();
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
    }

    private JSONObject privacyInfo() throws Exception {
        JSONObject o = new JSONObject();
        final ContentResolver cr = getContentResolver();
        put(o, "contacts", () -> queryCount(cr, ContactsContract.CommonDataKinds.Phone.CONTENT_URI));
        put(o, "calendar", () -> queryCount(cr, CalendarContract.Events.CONTENT_URI));
        put(o, "sms", () -> queryCount(cr, Telephony.Sms.CONTENT_URI));
        put(o, "callLog", () -> queryCount(cr, CallLog.Calls.CONTENT_URI));
        put(o, "accounts", () -> {
            AccountManager am = AccountManager.get(this);
            Account[] accts = am.getAccounts();
            JSONArray a = new JSONArray();
            for (Account ac : accts) a.put(ac.name + "|" + ac.type);
            return a;
        });
        put(o, "clipboard", () -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            ClipData clip = cm.getPrimaryClip();
            if (clip == null) return "null";
            JSONObject j = new JSONObject();
            j.put("itemCount", clip.getItemCount());
            j.put("label", clip.getDescription() == null ? null : String.valueOf(clip.getDescription().getLabel()));
            if (clip.getItemCount() > 0) {
                ClipData.Item it = clip.getItemAt(0);
                j.put("text", it.coerceToText(this) == null ? null : it.coerceToText(this).toString());
                j.put("uri", it.getUri() == null ? null : it.getUri().toString());
            }
            return j;
        });
        put(o, "camera", () -> {
            CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            return new JSONArray(Arrays.asList(ids));
        });
        put(o, "audio", () -> {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            JSONObject j = new JSONObject();
            j.put("microphoneMute", am.isMicrophoneMute());
            j.put("musicActive", am.isMusicActive());
            j.put("speakerphoneOn", am.isSpeakerphoneOn());
            j.put("ringerMode", am.getRingerMode());
            j.put("mode", am.getMode());
            j.put("musicVolume", am.getStreamVolume(AudioManager.STREAM_MUSIC));
            j.put("musicMax", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            return j;
        });
        put(o, "notification", () -> {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            JSONObject j = new JSONObject();
            if (Build.VERSION.SDK_INT >= 24) j.put("areNotificationsEnabled", nm.areNotificationsEnabled());
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel("probe_channel", "Probe channel",
                        NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }
            Notification.Builder nb;
            if (Build.VERSION.SDK_INT >= 26) {
                nb = new Notification.Builder(this, "probe_channel");
            } else {
                nb = new Notification.Builder(this);
            }
            nb.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Probe title")
                    .setContentText("Probe notification content")
                    .setAutoCancel(true);
            try {
                nm.notify(42, nb.build());
                j.put("postResult", "ok");
            } catch (Throwable t) {
                j.put("postResult", "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage());
            }
            try {
                android.service.notification.StatusBarNotification[] active = nm.getActiveNotifications();
                j.put("activeCount", active == null ? -1 : active.length);
                JSONArray aa = new JSONArray();
                if (active != null) {
                    for (android.service.notification.StatusBarNotification sbn : active) {
                        JSONObject n = new JSONObject();
                        n.put("id", sbn.getId());
                        n.put("tag", sbn.getTag());
                        Bundle ex = sbn.getNotification().extras;
                        n.put("title", ex == null ? null : String.valueOf(ex.getCharSequence(Notification.EXTRA_TITLE)));
                        n.put("text", ex == null ? null : String.valueOf(ex.getCharSequence(Notification.EXTRA_TEXT)));
                        n.put("priority", sbn.getNotification().priority);
                        n.put("visibility", sbn.getNotification().visibility);
                        aa.put(n);
                    }
                }
                j.put("active", aa);
            } catch (Throwable t) {
                j.put("activeError", "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage());
            }
            return j;
        });
        put(o, "rootEmulatorDeveloper", () -> {
            JSONObject j = new JSONObject();
            JSONObject files = new JSONObject();
            String[] su = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/su", "/data/local/su", "/system/sbin/su"};
            for (String p : su) files.put(p, new File(p).exists());
            j.put("suPaths", files);
            try {
                ProcessBuilder pb = new ProcessBuilder("sh", "-c", "which su 2>/dev/null");
                pb.redirectErrorStream(true);
                Process pr = pb.start();
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                InputStream in = pr.getInputStream();
                byte[] buf = new byte[1024];
                int n;
                long end = System.currentTimeMillis() + 1500;
                while (System.currentTimeMillis() < end && (n = in.read(buf)) != -1) b.write(buf, 0, n);
                pr.destroy();
                j.put("whichSu", new String(b.toByteArray(), "UTF-8").trim());
            } catch (Throwable t) {
                j.put("whichSu", "ERR:" + t.getMessage());
            }
            j.put("Build.TAGS", Build.TAGS);
            j.put("Build.FINGERPRINT", Build.FINGERPRINT);
            j.put("Build.MODEL", Build.MODEL);
            j.put("ro.debuggable", String.valueOf(prop("ro.debuggable")));
            j.put("ro.kernel.qemu", String.valueOf(prop("ro.kernel.qemu")));
            j.put("devQemuPipe", new File("/dev/qemu_pipe").exists());
            j.put("adb_enabled", Settings.Global.getString(cr, "adb_enabled"));
            j.put("development_settings_enabled", Settings.Global.getString(cr, "development_settings_enabled"));
            j.put("mock_location", Settings.Secure.getString(cr, "mock_location"));
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            j.put("vpnActive", nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
            JSONObject ifaces = new JSONObject();
            Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
            while (en != null && en.hasMoreElements()) {
                NetworkInterface ni = en.nextElement();
                ifaces.put(ni.getName(), ni.isUp());
            }
            j.put("interfaces", ifaces);
            j.put("httpProxyHostProp", String.valueOf(System.getProperty("http.proxyHost")));
            j.put("socksProxyHostProp", String.valueOf(System.getProperty("socksProxyHost")));
            return j;
        });
        put(o, "packageVisibility", () -> {
            PackageManager pm = getPackageManager();
            JSONObject j = new JSONObject();
            j.put("installedPackages", pm.getInstalledPackages(0).size());
            j.put("installedApplications", pm.getInstalledApplications(0).size());
            String[] pkgs = {"com.android.settings", "com.android.vending", "com.google.android.gms",
                    "com.android.chrome", "com.iosmaps.renderer.demo", "com.cloneprobe.sensor"};
            JSONObject pres = new JSONObject();
            for (String p : pkgs) {
                try {
                    pm.getPackageInfo(p, 0);
                    pres.put(p, true);
                } catch (Throwable t) {
                    pres.put(p, false);
                }
            }
            j.put("presence", pres);
            return j;
        });
        return o;
    }

    private JSONObject webviewInfo() throws Exception {
        JSONObject o = new JSONObject();
        put(o, "defaultUserAgent", () -> WebSettings.getDefaultUserAgent(this));
        put(o, "probe", () -> {
            final WebView[] holder = new WebView[1];
            final String[] out = new String[4];
            final CountDownLatch latch = new CountDownLatch(1);
            Handler main = new Handler(Looper.getMainLooper());
            main.post(new Runnable() {
                public void run() {
                    try {
                        WebView wv = new WebView(MainActivity.this);
                        holder[0] = wv;
                        WebSettings ws = wv.getSettings();
                        ws.setJavaScriptEnabled(true);
                        ws.setDatabaseEnabled(true);
                        out[0] = ws.getUserAgentString();
                        wv.setWebViewClient(new WebViewClient() {
                            @Override
                            public void onPageFinished(WebView view, String url) {
                                view.evaluateJavascript(
                                        "(document.body?document.body.innerText:'')",
                                        new ValueCallback<String>() {
                                            public void onReceiveValue(String value) {
                                                out[1] = value;
                                                latch.countDown();
                                            }
                                        });
                            }

                            @Override
                            public void onReceivedError(WebView view, int code, String desc, String url) {
                                out[2] = code + " " + desc + " " + url;
                                latch.countDown();
                            }
                        });
                        wv.loadUrl("http://httpbin.org/user-agent");
                    } catch (Throwable t) {
                        out[3] = "ERR:" + t.getClass().getSimpleName() + ":" + t.getMessage();
                        latch.countDown();
                    }
                }
            });
            boolean done = latch.await(8, TimeUnit.SECONDS);
            JSONObject j = new JSONObject();
            j.put("ua", out[0]);
            j.put("pageText", done ? out[1] : "TIMEOUT");
            j.put("error", out[2]);
            j.put("exception", out[3]);
            main.post(new Runnable() {
                public void run() {
                    try { if (holder[0] != null) holder[0].destroy(); } catch (Throwable ignored) {}
                }
            });
            return j;
        });
        return o;
    }

    private JSONObject broadcastsInfo() throws Exception {
        JSONObject o = new JSONObject();
        o.put("logFile", readText(new File(getFilesDir(), "broadcasts.log")));
        o.put("dynamic", new JSONArray(new ArrayList<String>(dynamicBc)));
        return o;
    }

    // ---------------- nested public components for manifest ----------------

    /** Non-exported second activity (manifest .MainActivity$SecondActivity on API-safe nested class). */
    public static class SecondActivity extends Activity {
        @Override
        protected void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            TextView tv = new TextView(this);
            tv.setText("Second Activity");
            setContentView(tv);
        }
    }

    /** Empty content provider to observe authority rewrites and provider hooks. */
    public static class ProbeProvider extends ContentProvider {
        @Override
        public boolean onCreate() {
            return true;
        }

        @Override
        public Cursor query(Uri uri, String[] projection, String selection,
                            String[] selectionArgs, String sortOrder) {
            return null;
        }

        @Override
        public String getType(Uri uri) {
            return null;
        }

        @Override
        public Uri insert(Uri uri, ContentValues values) {
            return null;
        }

        @Override
        public int delete(Uri uri, String selection, String[] selectionArgs) {
            return 0;
        }

        @Override
        public int update(Uri uri, ContentValues values, String selection,
                          String[] selectionArgs) {
            return 0;
        }
    }

    // ---------------- local test proxies ----------------

    /**
     * In-app loopback test proxies that make App Cloner proxy options observable.
     *
     * Purpose: all-options.json points App Cloner's HTTP proxy (127.0.0.1:18080),
     * WebView proxy (127.0.0.1:18081) and SOCKS proxy (127.0.0.1:11080) at these
     * listeners. Every hit is recorded in hits (capped 200) and logged under
     * CLONEPROBE PROXYHIT; the report's proxyServers section includes them.
     * Contract: loopback bind only, daemon threads, plain HTTP GET answers
     * PROBE_PROXY_HTTP_<tag>, HTTP CONNECT and SOCKS5 CONNECT tunnel to the real
     * target after logging. SOCKS5 accepts no-auth or username/password (0x02).
     * Errors are logged and never crash the app.
     */
    static final class LocalProxies {
        static final List<String> hits = Collections.synchronizedList(new ArrayList<String>());
        private static boolean started = false;

        static synchronized void start() {
            if (started) return;
            started = true;
            startHttpProxy(18080, "http-proxy");
            startHttpProxy(18081, "webview-proxy");
            startSocksProxy(11080, "socks-proxy");
        }

        private static void log(String s) {
            String line = System.currentTimeMillis() + " " + s;
            hits.add(line);
            if (hits.size() > 200) hits.remove(0);
            Log.i("CLONEPROBE", "PROXYHIT " + s);
        }

        private static void startHttpProxy(final int port, final String tag) {
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        ServerSocket ss = new ServerSocket();
                        ss.bind(new InetSocketAddress("127.0.0.1", port));
                        log(tag + " listening on " + port);
                        while (true) {
                            final Socket s = ss.accept();
                            Thread h = new Thread(new Runnable() {
                                public void run() { handleHttp(s, tag); }
                            });
                            h.setDaemon(true);
                            h.start();
                        }
                    } catch (Throwable e) {
                        log(tag + " bind-failed " + e);
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        private static String readLine(InputStream in) throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int c;
            while ((c = in.read()) != -1) {
                if (c == '\n') break;
                if (c != '\r') b.write(c);
                if (b.size() > 8192) break;
            }
            if (c == -1 && b.size() == 0) return null;
            return new String(b.toByteArray(), "UTF-8");
        }

        private static void handleHttp(final Socket s, final String tag) {
            try {
                final InputStream in = new BufferedInputStream(s.getInputStream());
                final OutputStream out = s.getOutputStream();
                String first = readLine(in);
                if (first == null) { s.close(); return; }
                String auth = null;
                String h;
                while ((h = readLine(in)) != null && h.length() > 0) {
                    if (h.toLowerCase(Locale.US).startsWith("proxy-authorization:")) auth = h;
                }
                log(tag + " " + first + (auth != null ? " " + auth : ""));
                if (first.startsWith("CONNECT ")) {
                    String target = first.split(" ")[1];
                    int idx = target.lastIndexOf(':');
                    String host = target.substring(0, idx);
                    int port = Integer.parseInt(target.substring(idx + 1));
                    final Socket up = new Socket();
                    up.connect(new InetSocketAddress(host, port), 6000);
                    out.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes("UTF-8"));
                    out.flush();
                    Thread rt = new Thread(new Runnable() {
                        public void run() { safePipe(up, out); }
                    });
                    rt.setDaemon(true);
                    rt.start();
                    pipe(in, up.getOutputStream());
                    try { up.close(); } catch (Throwable ignored) {}
                } else {
                    byte[] body = ("PROBE_PROXY_HTTP_" + tag).getBytes("UTF-8");
                    String resp = "HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: "
                            + body.length + "\r\nConnection: close\r\n\r\n";
                    out.write(resp.getBytes("UTF-8"));
                    out.write(body);
                    out.flush();
                }
            } catch (Throwable e) {
                log(tag + " err " + e);
            } finally {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }

        private static void startSocksProxy(final int port, final String tag) {
            Thread t = new Thread(new Runnable() {
                public void run() {
                    try {
                        ServerSocket ss = new ServerSocket();
                        ss.bind(new InetSocketAddress("127.0.0.1", port));
                        log(tag + " listening on " + port);
                        while (true) {
                            final Socket s = ss.accept();
                            Thread h = new Thread(new Runnable() {
                                public void run() { handleSocks(s, tag); }
                            });
                            h.setDaemon(true);
                            h.start();
                        }
                    } catch (Throwable e) {
                        log(tag + " bind-failed " + e);
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        private static void handleSocks(final Socket s, final String tag) {
            try {
                final DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                final OutputStream out = s.getOutputStream();
                int ver = in.readUnsignedByte();
                int n = in.readUnsignedByte();
                boolean userpass = false;
                for (int i = 0; i < n; i++) {
                    if (in.readUnsignedByte() == 2) userpass = true;
                }
                if (userpass) {
                    out.write(new byte[]{5, 2});
                    out.flush();
                    in.readUnsignedByte();
                    int ul = in.readUnsignedByte();
                    byte[] ub = new byte[ul];
                    in.readFully(ub);
                    int pl = in.readUnsignedByte();
                    byte[] pb = new byte[pl];
                    in.readFully(pb);
                    log(tag + " auth user=" + new String(ub, "UTF-8") + " pass=" + new String(pb, "UTF-8"));
                    out.write(new byte[]{1, 0});
                    out.flush();
                } else {
                    out.write(new byte[]{5, 0});
                    out.flush();
                }
                in.readUnsignedByte();
                int cmd = in.readUnsignedByte();
                in.readUnsignedByte();
                int atyp = in.readUnsignedByte();
                String host;
                if (atyp == 1) {
                    byte[] b = new byte[4];
                    in.readFully(b);
                    host = InetAddress.getByAddress(b).getHostAddress();
                } else if (atyp == 3) {
                    int l = in.readUnsignedByte();
                    byte[] b = new byte[l];
                    in.readFully(b);
                    host = new String(b, "UTF-8");
                } else {
                    byte[] b = new byte[16];
                    in.readFully(b);
                    host = InetAddress.getByAddress(b).getHostAddress();
                }
                int port = (in.readUnsignedByte() << 8) | in.readUnsignedByte();
                log(tag + " ver=" + ver + " cmd=" + cmd + " target=" + host + ":" + port);
                if (cmd != 1) {
                    out.write(new byte[]{5, 7, 0, 1, 0, 0, 0, 0, 0, 0});
                    out.flush();
                    return;
                }
                final Socket up = new Socket();
                up.connect(new InetSocketAddress(host, port), 6000);
                out.write(new byte[]{5, 0, 0, 1, 0, 0, 0, 0, 0, 0});
                out.flush();
                Thread rt = new Thread(new Runnable() {
                    public void run() { safePipe(up, out); }
                });
                rt.setDaemon(true);
                rt.start();
                pipe(in, up.getOutputStream());
                try { up.close(); } catch (Throwable ignored) {}
            } catch (Throwable e) {
                log(tag + " err " + e);
            } finally {
                try { s.close(); } catch (Throwable ignored) {}
            }
        }

        private static void safePipe(Socket from, OutputStream out) {
            try {
                pipe(from.getInputStream(), out);
            } catch (Throwable ignored) {
            }
        }

        private static void pipe(InputStream in, OutputStream out) {
            byte[] buf = new byte[8192];
            int n;
            try {
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    out.flush();
                }
            } catch (Throwable ignored) {
            } finally {
                try { out.close(); } catch (Throwable ignored) {}
            }
        }
    }
}
