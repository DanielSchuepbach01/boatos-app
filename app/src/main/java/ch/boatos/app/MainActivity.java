package ch.boatos.app;

import android.app.Activity;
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
