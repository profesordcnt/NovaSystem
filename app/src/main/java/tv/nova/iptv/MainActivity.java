package tv.nova.iptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Nova IPTV Android kabuğu: siteyi tam ekran bir WebView içinde açar ve
 * cihaza özgü işleri üstlenir (tam ekran video, yatay kilit, PiP, kumanda tuşları, TV desteği).
 * Tüm arayüz ve hesap işleri sunucudaki siteden gelir; site güncellenince uygulama da güncellenmiş olur.
 */
public class MainActivity extends Activity {
    private static final String VERSION = "1.0.0";
    private static final int REQ_FILE = 77;

    private SharedPreferences prefs;
    private FrameLayout root;
    private WebView web;
    private LinearLayout errorBox;
    private TextView errorText;
    private View customView;
    private WebChromeClient.CustomViewCallback customCb;
    private ValueCallback<Uri[]> fileCb;
    private String baseUrl = "";
    private boolean errored = false;
    private boolean inPip = false;
    private long lastBack = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("nova", MODE_PRIVATE);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF070A13);
        setContentView(root);
        try {
            web = new WebView(this);
        } catch (Throwable t) {
            TextView tv = new TextView(this);
            tv.setTextColor(Color.WHITE); tv.setPadding(48, 96, 48, 48);
            tv.setText("Bu cihazda WebView bulunamadı veya güncelleniyor.\nPlay Store'dan \"Android System WebView\" uygulamasını güncelleyip tekrar dene.");
            root.addView(tv);
            return;
        }
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        buildErrorBox();
        setupWebView();
        baseUrl = prefs.getString("url", "");
        if (baseUrl.isEmpty()) askServer(true); else load();
    }

    // ───────── sunucu adresi ─────────
    private String normalize(String s) {
        s = s == null ? "" : s.trim();
        if (s.isEmpty()) return "";
        if (!s.matches("(?i)^https?://.*")) s = "http://" + s;
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        Uri u = Uri.parse(s);
        return (u.getHost() == null || u.getHost().isEmpty()) ? "" : s;
    }

    private void askServer(final boolean first) {
        final EditText in = new EditText(this);
        in.setSingleLine(true);
        in.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        in.setHint("http://adres:port");
        String cur = baseUrl.isEmpty() ? getString(R.string.nova_default_url) : baseUrl;
        in.setText(cur);
        in.setSelection(in.getText().length());
        LinearLayout box = new LinearLayout(this);
        box.setPadding(48, 16, 48, 0);
        box.addView(in, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        AlertDialog.Builder d = new AlertDialog.Builder(this)
                .setTitle("Nova sunucu adresi")
                .setMessage("Sitenin adresini yaz (örn. novasystemiptv.duckdns.org:25949).")
                .setView(box)
                .setCancelable(!first)
                .setPositiveButton("Bağlan", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        String n = normalize(in.getText().toString());
                        if (n.isEmpty()) { Toast.makeText(MainActivity.this, "Geçerli bir adres yaz.", Toast.LENGTH_SHORT).show(); askServer(first); return; }
                        baseUrl = n; prefs.edit().putString("url", n).apply(); load();
                    }
                });
        if (!first) d.setNegativeButton("Vazgeç", null);
        d.show();
    }

    private void load() {
        errored = false;
        errorBox.setVisibility(View.GONE);
        web.loadUrl(baseUrl + "/");
        web.requestFocus();
    }

    // ───────── WebView ─────────
    private void setupWebView() {
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setBuiltInZoomControls(false);
        ws.setSupportZoom(false);
        ws.setLoadWithOverviewMode(true);
        ws.setCacheMode(WebSettings.LOAD_DEFAULT);
        ws.setUserAgentString(ws.getUserAgentString() + " NovaApp/" + VERSION + " Android");
        CookieManager.getInstance().setAcceptCookie(true);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setBackgroundColor(0xFF070A13);
        web.addJavascriptInterface(new Bridge(), "NovaApp");

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return route(Uri.parse(url)); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return route(r.getUrl()); }
            @Override public void onPageStarted(WebView v, String url, Bitmap f) { errored = false; }
            @Override public void onPageFinished(WebView v, String url) { if (!errored) errorBox.setVisibility(View.GONE); }
            @Override public void onReceivedError(WebView v, int code, String desc, String failingUrl) {
                if (Build.VERSION.SDK_INT < 23) showError(desc);
            }
            @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (Build.VERSION.SDK_INT >= 23 && r.isForMainFrame()) showError(e.getDescription() == null ? "" : e.getDescription().toString());
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View view, CustomViewCallback cb) {
                if (customView != null) { cb.onCustomViewHidden(); return; }
                customView = view; customCb = cb;
                root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.INVISIBLE);
                enterFull();
            }
            @Override public void onHideCustomView() { hideCustom(); }
            @Override public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try { startActivityForResult(p.createIntent(), REQ_FILE); }
                catch (ActivityNotFoundException e) { fileCb = null; return false; }
                return true;
            }
        });
    }

    private boolean route(Uri u) {
        String host = Uri.parse(baseUrl).getHost();
        String scheme = u.getScheme() == null ? "" : u.getScheme();
        if ((scheme.equals("http") || scheme.equals("https")) && host != null && host.equalsIgnoreCase(u.getHost())) return false;
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
        return true;
    }

    private void buildErrorBox() {
        errorBox = new LinearLayout(this);
        errorBox.setOrientation(LinearLayout.VERTICAL);
        errorBox.setGravity(Gravity.CENTER);
        errorBox.setBackgroundColor(0xFF070A13);
        errorBox.setPadding(64, 64, 64, 64);
        errorBox.setVisibility(View.GONE);
        errorBox.setClickable(true);
        TextView t = new TextView(this);
        t.setText("Sunucuya ulaşılamıyor");
        t.setTextColor(Color.WHITE); t.setTextSize(22); t.setTypeface(Typeface.DEFAULT_BOLD); t.setGravity(Gravity.CENTER);
        errorText = new TextView(this);
        errorText.setTextColor(0xFF8B95B5); errorText.setTextSize(15); errorText.setGravity(Gravity.CENTER); errorText.setPadding(0, 24, 0, 40);
        Button retry = new Button(this); retry.setText("Tekrar dene");
        retry.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(); } });
        Button change = new Button(this); change.setText("Sunucuyu değiştir");
        change.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { askServer(false); } });
        errorBox.addView(t); errorBox.addView(errorText); errorBox.addView(retry); errorBox.addView(change);
        root.addView(errorBox, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showError(String why) {
        errored = true;
        errorText.setText(baseUrl + "\n" + (why == null || why.isEmpty() ? "İnternet bağlantını ve sunucunun açık olduğunu kontrol et." : why));
        errorBox.setVisibility(View.VISIBLE);
        errorBox.bringToFront();
        Button first = (Button) errorBox.getChildAt(2);
        if (first != null) first.requestFocus();
    }

    // ───────── tam ekran video ─────────
    @SuppressWarnings("deprecation")
    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void enterFull() {
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        applyImmersive();
    }

    @SuppressWarnings("deprecation")
    private void hideCustom() {
        if (customView == null) return;
        root.removeView(customView);
        customView = null;
        if (customCb != null) { try { customCb.onCustomViewHidden(); } catch (Exception ignored) { } customCb = null; }
        web.setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        web.requestFocus();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && customView != null) applyImmersive();
    }

    // ───────── yaşam döngüsü, tuşlar, PiP ─────────
    @Override public void onBackPressed() {
        if (customView != null) { hideCustom(); return; }
        if (errorBox != null && errorBox.getVisibility() == View.VISIBLE) { finish(); return; }
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        long now = System.currentTimeMillis();
        if (now - lastBack < 2000) finish();
        else { lastBack = now; Toast.makeText(this, "Çıkmak için tekrar geri bas", Toast.LENGTH_SHORT).show(); }
    }

    private void sendKey(int code) {
        if (web == null) return;
        web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        web.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                sendKey(KeyEvent.KEYCODE_PAGE_UP); return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                sendKey(KeyEvent.KEYCODE_PAGE_DOWN); return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (web != null) web.evaluateJavascript("(function(){var b=document.getElementById('ppBtn');if(b)b.click();})()", null);
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (customView != null && Build.VERSION.SDK_INT >= 26) {
            try { enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build()); } catch (Exception ignored) { }
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean isInPip, android.content.res.Configuration c) {
        super.onPictureInPictureModeChanged(isInPip, c);
        inPip = isInPip;
    }

    @Override protected void onPause() { super.onPause(); if (web != null && !inPip) web.onPause(); }
    @Override protected void onResume() { super.onResume(); if (web != null) { web.onResume(); } }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_FILE && fileCb != null) {
            Uri[] r = WebChromeClient.FileChooserParams.parseResult(res, data);
            fileCb.onReceiveValue(r); fileCb = null; return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override protected void onDestroy() {
        if (web != null) { root.removeView(web); web.destroy(); }
        super.onDestroy();
    }

    /** Site tarafı bu köprüyü window.NovaApp olarak görür. */
    private class Bridge {
        @JavascriptInterface public String version() { return VERSION; }
        @JavascriptInterface public void changeServer() { runOnUiThread(new Runnable() { @Override public void run() { askServer(false); } }); }
        @JavascriptInterface public void exit() { runOnUiThread(new Runnable() { @Override public void run() { finish(); } }); }
    }
}
