package com.kacperports.chargectl;

import android.app.Activity;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.os.Bundle;
import android.util.Base64;
import android.view.View;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

public class MainActivity extends Activity {

    /** KernelSU module install dir (if the module is installed, the app only acts as its UI). */
    static final String MOD_PATH = "/data/adb/modules/chargectl";
    /** Where the standalone app keeps its copy of the scripts. */
    static final String APP_BASE = "/data/adb/chargectl/mod";

    private final RootShell shell = RootShell.get();
    private WebView web;
    private volatile String base = APP_BASE;

    static String daemonCmd(String base) {
        return "[ -f " + base + "/chargectl.sh ] && (MOD=" + base + " setsid sh " + base
                + "/chargectl.sh daemon >/dev/null 2>&1 </dev/null &)";
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        int bg = night ? 0xFF141218 : 0xFFFEF7FF;
        Window w = getWindow();
        w.setStatusBarColor(bg);
        w.setNavigationBarColor(bg);
        if (!night) {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }

        web = new WebView(this);
        web.setBackgroundColor(bg);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLongClickable(false);
        web.setOnLongClickListener(v -> true);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setSupportZoom(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url.startsWith("app://retry")) {
                    recreate();
                    return true;
                }
                return false;
            }
        });
        setContentView(web);

        new Thread(this::init).start();
    }

    private void init() {
        RootShell.Result id = shell.run("id -u", 30000);
        if (!id.out.trim().equals("0")) {
            final String detail = id.out.trim();
            runOnUiThread(() -> showNoRoot(detail));
            return;
        }
        boolean hasModule = shell.run("[ -d " + MOD_PATH + " ] && echo y", 10000).out.contains("y");
        if (hasModule) {
            base = MOD_PATH;
        } else {
            base = APP_BASE;
            install();
        }
        shell.run(daemonCmd(base), 10000);
        runOnUiThread(() -> {
            web.addJavascriptInterface(new Bridge(), "ksu");
            web.loadUrl("file:///android_asset/index.html");
        });
    }

    /** Copies chargectl.sh and its default config into /data/adb/chargectl/mod (once per app version). */
    private void install() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            String ver = pi.versionName == null ? "0" : pi.versionName;
            String have = shell.run("cat " + APP_BASE + "/.ver 2>/dev/null", 10000).out.trim();
            if (ver.equals(have)) return;
            shell.run("mkdir -p " + APP_BASE, 10000);
            String[] files = getAssets().list("mod");
            if (files == null) return;
            for (String f : files) {
                String b64 = Base64.encodeToString(readAsset("mod/" + f), Base64.NO_WRAP);
                shell.run("printf %s '" + b64 + "' | base64 -d > " + APP_BASE + "/" + f, 20000);
            }
            shell.run("chmod 755 " + APP_BASE + "/*.sh; [ -s " + APP_BASE + "/chargectl.sh ] && echo " + ver
                    + " > " + APP_BASE + "/.ver", 10000);
        } catch (Exception ignored) {
        }
    }

    private byte[] readAsset(String name) throws Exception {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    private void showNoRoot(String detail) {
        String html = "<html><body style='font-family:sans-serif;background:#141218;color:#e6e0e9;padding:28px'>"
                + "<h2>Root access required</h2>"
                + "<p style='color:#9a94a3;line-height:1.5'>Charging Control needs root to change charging limits. "
                + "Allow root for this app in KernelSU / Magisk (Superuser), then tap Retry.</p>"
                + "<p><a href='app://retry' style='display:inline-block;margin-top:12px;padding:16px 28px;"
                + "border-radius:30px;background:#d0bcff;color:#381e72;font-weight:700;text-decoration:none'>Retry</a></p>"
                + "<p style='font-size:11px;color:#9a94a3'>" + android.text.TextUtils.htmlEncode(detail) + "</p>"
                + "</body></html>";
        web.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    /** Exposed to the page as "ksu" so the same UI works in the KernelSU WebUI and in this app. */
    public final class Bridge {
        @JavascriptInterface
        public String base() {
            return base;
        }

        @JavascriptInterface
        public void exec(final String cmd, String opts, final String cb) {
            new Thread(() -> {
                RootShell.Result r = shell.run(cmd, 20000);
                final String js = "window[" + JSONObject.quote(cb) + "](" + r.code + ","
                        + JSONObject.quote(r.out) + ",'');";
                web.post(() -> web.evaluateJavascript(js, null));
            }).start();
        }
    }

    @Override
    protected void onDestroy() {
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
