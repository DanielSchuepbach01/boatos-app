package ch.boatos.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.provider.Settings;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.webkit.*;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.ArrayList;

/** BoatOS: a thin, camera-capable window around the BoatOS page on claude.ai. */
public class MainActivity extends Activity {
    static final String START = "https://claude.ai/artifact/3jZjyjCcHZVDMXgSR1TRcw";
    static final int REQ_FILE = 41;
    static final String RELEASES = "https://api.github.com/repos/DanielSchuepbach01/boatos-app/releases/latest";
    static final String ACTION_INSTALL = "ch.boatos.app.INSTALL";
    String pendingApk;
    WebView web;
    ValueCallback<Uri[]> pending;
    Uri cameraUri;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", "") + " BoatOSApp/1.0");
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);
        web.addJavascriptInterface(new Bridge(), "BoatOSApp");

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String host = r.getUrl().getHost();
                if (host != null && (host.endsWith("claude.ai") || host.endsWith("anthropic.com")
                        || host.endsWith("claudeusercontent.com") || host.endsWith("google.com") || host.endsWith("apple.com"))) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception e) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (pending != null) pending.onReceiveValue(null);
                pending = cb;
                return openChooser(p);
            }
        });
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            if (url.startsWith("blob:") || url.startsWith("data:")) {
                String name = URLUtil.guessFileName(url, cd, mime);
                web.evaluateJavascript("(function(){var x=new XMLHttpRequest();x.open('GET','" + url + "');x.responseType='blob';"
                    + "x.onload=function(){var r=new FileReader();r.onload=function(){BoatOSApp.save('" + name + "',r.result)};r.readAsDataURL(x.response)};x.send()})()", null);
            } else {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception e) { }
            }
        });
        if (b != null) web.restoreState(b); else web.loadUrl(START);
        checkUpdate(false);
    }

    // ---------- Updates über GitHub-Releases ----------
    void checkUpdate(final boolean manual) {
        final SharedPreferences sp = getSharedPreferences("boatos", MODE_PRIVATE);
        if (!manual && System.currentTimeMillis() - sp.getLong("lastCheck", 0) < 6L * 3600 * 1000) return;
        sp.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(RELEASES).openConnection();
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "BoatOS-App");
                c.setConnectTimeout(10000); c.setReadTimeout(15000);
                if (c.getResponseCode() != 200) return;
                JSONObject rel = new JSONObject(read(c.getInputStream()));
                String tag = rel.optString("tag_name", "");
                int latest = Integer.parseInt(tag.substring(tag.lastIndexOf('.') + 1));
                String apk = null;
                JSONArray as = rel.optJSONArray("assets");
                for (int i = 0; as != null && i < as.length(); i++) {
                    JSONObject a = as.getJSONObject(i);
                    if (a.optString("name").endsWith(".apk")) apk = a.optString("browser_download_url");
                }
                final String url = apk;
                final String name = tag.replace("v", "");
                if (latest > BuildConfig.VERSION_CODE && url != null) {
                    runOnUiThread(() -> new AlertDialog.Builder(this)
                        .setTitle("Update verfügbar")
                        .setMessage("BoatOS " + name + " ist bereit (installiert: " + BuildConfig.VERSION_NAME + "). Jetzt installieren? Deine Daten bleiben erhalten.")
                        .setPositiveButton("Installieren", (d, w) -> install(url))
                        .setNegativeButton("Später", null).show());
                } else if (manual) {
                    runOnUiThread(() -> Toast.makeText(this, "BoatOS ist aktuell (" + BuildConfig.VERSION_NAME + ")", Toast.LENGTH_SHORT).show());
                }
            } catch (Exception e) { }
        }).start();
    }

    static String read(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    void install(final String url) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingApk = url;
            Toast.makeText(this, "Bitte «Apps installieren erlauben» für BoatOS einschalten und zurückkehren", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        Toast.makeText(this, "Update wird geladen …", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setRequestProperty("User-Agent", "BoatOS-App");
                c.setInstanceFollowRedirects(true);
                PackageInstaller pi = getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                int id = pi.createSession(sp);
                PackageInstaller.Session s = pi.openSession(id);
                OutputStream out = s.openWrite("boatos.apk", 0, -1);
                InputStream in = c.getInputStream();
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                s.fsync(out);
                out.close();
                Intent cb = new Intent(this, MainActivity.class).setAction(ACTION_INSTALL);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                s.commit(PendingIntent.getActivity(this, 7, cb, flags).getIntentSender());
                s.close();
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Update fehlgeschlagen: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (!ACTION_INSTALL.equals(i.getAction())) return;
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = (Intent) i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) startActivity(confirm);
        } else if (st != PackageInstaller.STATUS_SUCCESS) {
            String m = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Toast.makeText(this, "Update nicht installiert" + (m != null ? ": " + m : ""), Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingApk != null && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
            String u = pendingApk; pendingApk = null; install(u);
        } else checkUpdate(false);
    }

    boolean openChooser(WebChromeClient.FileChooserParams p) {
        String[] types = p.getAcceptTypes();
        StringBuilder acc = new StringBuilder();
        boolean images = false;
        for (String t : types) { if (t != null && t.length() > 0) { acc.append(t).append(','); if (t.startsWith("image")) images = true; } }
        if (acc.length() == 0) images = true;
        Intent cam = null;
        if (images) {
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, "BoatOS_" + System.currentTimeMillis() + ".jpg");
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                cam.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
                cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception e) { cam = null; cameraUri = null; }
        }
        try {
            if (p.isCaptureEnabled() && cam != null) { startActivityForResult(cam, REQ_FILE); return true; }
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            String a = acc.toString();
            if (a.contains("pdf") && !a.contains("image")) pick.setType("application/pdf");
            else if (a.contains("image") && !a.contains("pdf")) pick.setType("image/*");
            else { pick.setType("*/*"); pick.putExtra(Intent.EXTRA_MIME_TYPES, a.length() > 0 ? a.split(",") : new String[]{"*/*"}); }
            if (p.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            Intent chooser = Intent.createChooser(pick, "Foto oder Datei");
            if (cam != null) chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{cam});
            startActivityForResult(chooser, REQ_FILE);
            return true;
        } catch (Exception e) {
            pending = null;
            Toast.makeText(this, "Keine Kamera- oder Datei-App gefunden", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_FILE || pending == null) return;
        Uri[] out = null;
        if (res == RESULT_OK) {
            ArrayList<Uri> list = new ArrayList<>();
            if (data != null && data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) list.add(data.getClipData().getItemAt(i).getUri());
            } else if (data != null && data.getData() != null) {
                list.add(data.getData());
            } else if (cameraUri != null) {
                list.add(cameraUri);
            }
            if (!list.isEmpty()) out = list.toArray(new Uri[0]);
        } else if (cameraUri != null) {
            try { getContentResolver().delete(cameraUri, null, null); } catch (Exception e) { }
        }
        pending.onReceiveValue(out);
        pending = null;
        cameraUri = null;
    }

    class Bridge {
        @JavascriptInterface public void save(String name, String dataUrl) {
            try {
                byte[] bytes = Base64.decode(dataUrl.substring(dataUrl.indexOf(',') + 1), Base64.DEFAULT);
                OutputStream os;
                if (Build.VERSION.SDK_INT >= 29) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/BoatOS");
                    Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    os = getContentResolver().openOutputStream(u);
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BoatOS");
                    dir.mkdirs();
                    os = new FileOutputStream(new File(dir, name));
                }
                os.write(bytes);
                os.close();
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Gespeichert in Downloads/BoatOS: " + name, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Speichern nicht möglich", Toast.LENGTH_LONG).show());
            }
        }
    }

    @Override public void onBackPressed() { if (web.canGoBack()) web.goBack(); else super.onBackPressed(); }
    @Override protected void onSaveInstanceState(Bundle o) { super.onSaveInstanceState(o); web.saveState(o); }
    @Override protected void onPause() { super.onPause(); CookieManager.getInstance().flush(); }
}
