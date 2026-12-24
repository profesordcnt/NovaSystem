package tv.nova.iptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Rational;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.DownloadListener;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import org.json.JSONObject;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ProgressBar;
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
    private static final String VERSION = "1.7.0";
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
    private ProgressBar bar;
    private ConnectivityManager.NetworkCallback netCb;
    private boolean clearHist = false;
    private String baseUa = "";
    private boolean playing = false;
    private String playTitle = "Nova IPTV";
    private static MainActivity inst;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoRetry = new Runnable() {
        @Override public void run() {
            if (errored && !baseUrl.isEmpty() && web != null) { load(); }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        inst = this;
        prefs = getSharedPreferences("nova", MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED && !prefs.getBoolean("askedNotif", false)) {
            prefs.edit().putBoolean("askedNotif", true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 5);
        }
        installCrashLog();
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF070A13);
        getWindow().setStatusBarColor(0xFF070A13);
        getWindow().setNavigationBarColor(0xFF070A13);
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
        buildBar();
        setupWebView();
        watchNetwork();
        baseUrl = prefs.getString("url", "");
        showLastCrash();
        startFlow();
    }

    // ───────── çökme kaydı: uygulama çökerse bir sonraki açılışta nedenini gösterir ─────────
    private void installCrashLog() {
        final Thread.UncaughtExceptionHandler old = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                try {
                    java.io.StringWriter sw = new java.io.StringWriter();
                    e.printStackTrace(new java.io.PrintWriter(sw));
                    String txt = "v" + VERSION + " Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ") " + Build.MODEL + "\n" + sw;
                    if (txt.length() > 3500) txt = txt.substring(0, 3500);
                    prefs.edit().putString("crash", txt).commit();
                } catch (Throwable ignored) { }
                if (old != null) old.uncaughtException(t, e);
            }
        });
    }

    private void showLastCrash() {
        final String c = prefs.getString("crash", "");
        if (c == null || c.isEmpty()) return;
        prefs.edit().remove("crash").apply();
        new AlertDialog.Builder(this)
                .setTitle("Uygulama son seferde kapandı")
                .setMessage("Bu hata metnini geliştiriciye gönder:\n\n" + c)
                .setPositiveButton("Kopyala", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("nova-hata", c)); Toast.makeText(MainActivity.this, "Kopyalandı", Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) { }
                    }
                })
                .setNegativeButton("Kapat", null)
                .show();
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

    // ───────── cihaz türü: ilk kurulumda sorulur (telefon / TV) ─────────
    private boolean isTvDevice() {
        try {
            android.app.UiModeManager um = (android.app.UiModeManager) getSystemService(UI_MODE_SERVICE);
            if (um != null && um.getCurrentModeType() == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) return true;
        } catch (Exception ignored) { }
        return getPackageManager().hasSystemFeature("android.software.leanback") || !getPackageManager().hasSystemFeature("android.hardware.touchscreen");
    }

    private boolean tvMode() {
        String m = prefs.getString("mode", "");
        return m.isEmpty() ? isTvDevice() : "tv".equals(m);
    }

    private boolean lowRam() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am == null) return false;
            if (android.os.Build.VERSION.SDK_INT >= 19 && am.isLowRamDevice()) return true;
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            return mi.totalMem > 0 && mi.totalMem <= 3L * 1024 * 1024 * 1024;
        } catch (Exception e) { return false; }
    }

    private void applyUa() {
        if (web == null || baseUa.isEmpty()) return;
        web.getSettings().setUserAgentString(baseUa + " NovaApp/" + VERSION + " Android" + (tvMode() ? " NovaTV" : "") + (lowRam() ? " NovaLite" : ""));
    }

    /** UA içinden WebView (Chrome) ana sürümü; bulunamazsa 0 */
    private int webViewMajor() {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Chrome/(\\d+)").matcher(baseUa);
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (Throwable e) { return 0; }
    }

    /** WebView çok eskiyse (Chrome < 85) bir kez uyar: ekranlar bozuk/yavaş çalışabilir, güncelleme önerilir. */
    private void checkWebView() {
        final int v = webViewMajor();
        if (v == 0 || v >= 85) return;
        if (prefs.getInt("wvWarned", 0) == v) return;   // aynı sürüm için tekrar sorma
        new AlertDialog.Builder(this)
                .setTitle("WebView güncel değil")
                .setMessage("Cihazındaki Android System WebView çok eski (Chrome " + v + "). Nova bazı ekranları bozuk gösterebilir ve yavaş çalışabilir.\n\nMümkünse Play Store'dan \"Android System WebView\" uygulamasını güncelle.")
                .setPositiveButton("Güncelle", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.webview"))); }
                    catch (Throwable e) { try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.webview"))); } catch (Throwable e2) { Toast.makeText(MainActivity.this, "Bu cihazda Play Store bulunamadı.", Toast.LENGTH_LONG).show(); } }
                } })
                .setNeutralButton("Bir daha sorma", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { prefs.edit().putInt("wvWarned", v).apply(); } })
                .setNegativeButton("Şimdi değil", null)
                .show();
    }

    private void startFlow() {
        if (prefs.getString("mode", "").isEmpty()) askMode();
        else if (baseUrl.isEmpty()) askServer(true);
        else load();
    }

    private void askMode() {
        final int[] sel = { isTvDevice() ? 1 : 0 };
        new AlertDialog.Builder(this)
                .setTitle("Bu cihazı nasıl kullanacaksın?")
                .setSingleChoiceItems(new String[] { "Telefon / tablet (dokunmatik)", "Televizyon (kumanda ile)" }, sel[0], new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) { sel[0] = which; }
                })
                .setCancelable(false)
                .setPositiveButton("Devam", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        prefs.edit().putString("mode", sel[0] == 1 ? "tv" : "phone").apply();
                        applyUa();
                        startFlow();
                    }
                })
                .show();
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
        clearHist = true;
        errorBox.setVisibility(View.GONE);
        web.loadUrl(baseUrl + "/");
        web.requestFocus();
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private void buildBar() {
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgressTintList(ColorStateList.valueOf(0xFF8B7BFF));
        bar.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        lp.gravity = Gravity.TOP;
        root.addView(bar, lp);
    }

    /** Hata ekranındayken internet geri gelirse sayfayı kendiliğinden yeniler. */
    private void watchNetwork() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return;
            netCb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) {
                    runOnUiThread(new Runnable() { @Override public void run() { if (errored && !baseUrl.isEmpty()) load(); } });
                }
            };
            cm.registerNetworkCallback(new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), netCb);
        } catch (Exception ignored) { netCb = null; }
    }

    private boolean pref(String k) { return prefs.getBoolean(k, true); }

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
        baseUa = ws.getUserAgentString();
        applyUa();
        checkWebView();
        CookieManager.getInstance().setAcceptCookie(true);
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setBackgroundColor(0xFF070A13);
        web.addJavascriptInterface(new Bridge(), "NovaApp");
        web.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                // APK / yedek gibi indirmeleri cihazın tarayıcısına devret
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Exception ignored) { }
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView v, String url) { return route(Uri.parse(url)); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return route(r.getUrl()); }
            @Override public void onPageStarted(WebView v, String url, Bitmap f) { errored = false; }
            @Override public void onPageFinished(WebView v, String url) {
                if (errored) return;
                errorBox.setVisibility(View.GONE);
                if (clearHist) { clearHist = false; v.clearHistory(); }
                CookieManager.getInstance().flush();
            }
            @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                // WebView işlemi çöktü/öldürüldü (bellek): uygulamayı çökertmek yerine yeniden başlat
                runOnUiThread(new Runnable() { @Override public void run() { recreate(); } });
                return true;
            }
            @Override public void onReceivedError(WebView v, int code, String desc, String failingUrl) {
                if (Build.VERSION.SDK_INT < 23 && failingUrl != null && failingUrl.startsWith(baseUrl)) showError(desc);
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
            @Override public void onProgressChanged(WebView v, int p) {
                if (bar == null) return;
                bar.setProgress(p);
                bar.setVisibility(p >= 100 ? View.GONE : View.VISIBLE);
            }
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
        handler.removeCallbacks(autoRetry);
        handler.postDelayed(autoRetry, 10000);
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
        if (pref("landscape")) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        if (pref("awake")) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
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
        if (web != null && pageReady) {
            web.evaluateJavascript("(function(){try{return window.novaBack?window.novaBack():false}catch(e){return false}})()", new ValueCallback<String>() {
                @Override public void onReceiveValue(String v) {
                    if ("true".equals(v)) return;
                    if (web != null && web.canGoBack()) { web.goBack(); return; }
                    exitOnDoubleBack();
                }
            });
            return;
        }
        if (web != null && web.canGoBack()) { web.goBack(); return; }
        exitOnDoubleBack();
    }

    private boolean pageReady = true;

    private void exitOnDoubleBack() {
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
        if (customView != null && pref("pip") && Build.VERSION.SDK_INT >= 26) {
            try { enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build()); } catch (Exception ignored) { }
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean isInPip, android.content.res.Configuration c) {
        super.onPictureInPictureModeChanged(isInPip, c);
        inPip = isInPip;
    }

    private boolean pipNow() { return inPip || (Build.VERSION.SDK_INT >= 24 && isInPictureInPictureMode()); }

    @Override protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
        if (web == null) return;
        if (pipNow()) return;
        if (playing && pref("bg")) { startBgService(); return; }  // ses sürsün: WebView'i durdurma
        web.onPause();
    }

    private void startBgService() {
        try {
            Intent i = new Intent(this, PlaybackService.class).putExtra(PlaybackService.EXTRA_TITLE, playTitle);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Exception ignored) { }
    }

    private void stopBgService() { try { stopService(new Intent(this, PlaybackService.class)); } catch (Exception ignored) { } }

    /** Bildirimdeki "Durdur" düğmesi. */
    static void stopFromNotification() {
        final MainActivity a = inst;
        if (a == null || a.web == null) return;
        a.runOnUiThread(new Runnable() { @Override public void run() {
            a.web.evaluateJavascript("(function(){var v=document.getElementById('video');if(v)v.pause();})()", null);
            a.playing = false;
            if (!a.hasWindowFocus()) a.web.onPause();
        } });
    }

    @Override protected void onStop() {
        super.onStop();
        // PiP penceresi kapatılırsa (X) etkinlik durur: videoyu da durdur
        if (web != null && !pipNow() && !(playing && pref("bg"))) web.onPause();
    }
    @Override protected void onResume() { super.onResume(); stopBgService(); if (web != null) { web.onResume(); } }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == IntentIntegrator.REQUEST_CODE) {
            IntentResult r = IntentIntegrator.parseActivityResult(req, res, data);
            String text = r == null ? null : r.getContents();
            if (text != null && web != null) {
                // JSONObject.quote: metni güvenle JS dizesine çevirir
                web.evaluateJavascript("window.onNovaScan&&window.onNovaScan(" + JSONObject.quote(text) + ")", null);
            }
            return;
        }
        if (req == REQ_FILE && fileCb != null) {
            Uri[] r = WebChromeClient.FileChooserParams.parseResult(res, data);
            fileCb.onReceiveValue(r); fileCb = null; return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopBgService();
        if (inst == this) inst = null;
        if (netCb != null) { try { ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCb); } catch (Exception ignored) { } netCb = null; }
        if (web != null) { root.removeView(web); web.destroy(); }
        super.onDestroy();
    }

    /** Site tarafı bu köprüyü window.NovaApp olarak görür. */
    private class Bridge {
        @JavascriptInterface public String version() { return VERSION; }
        @JavascriptInterface public String getMode() { return tvMode() ? "tv" : "phone"; }
        @JavascriptInterface public void setMode(final String m) {
            if (!"tv".equals(m) && !"phone".equals(m)) return;
            prefs.edit().putString("mode", m).apply();
            runOnUiThread(new Runnable() { @Override public void run() { applyUa(); } });
        }
        @JavascriptInterface public void changeServer() { runOnUiThread(new Runnable() { @Override public void run() { askServer(false); } }); }
        @JavascriptInterface public String getSettings() {
            return "{\"landscape\":" + pref("landscape") + ",\"pip\":" + pref("pip") + ",\"awake\":" + pref("awake") + ",\"bg\":" + pref("bg") + "}";
        }
        @JavascriptInterface public void setSetting(String key, boolean on) {
            if ("landscape".equals(key) || "pip".equals(key) || "awake".equals(key) || "bg".equals(key)) prefs.edit().putBoolean(key, on).apply();
        }
        @JavascriptInterface public void setPlaying(boolean on, String title) {
            playing = on;
            if (title != null && !title.trim().isEmpty()) playTitle = title.trim();
        }
        @JavascriptInterface public int webView() { return webViewMajor(); }
        @JavascriptInterface public void setTheme(String bg, String accent) {
            try { getSharedPreferences("nova", 0).edit().putString("themeBg", bg).putString("themeAccent", accent).apply(); } catch (Throwable ignored) {}
        }
        @JavascriptInterface public void scanQr() {
            runOnUiThread(new Runnable() { @Override public void run() {
                try {
                    new IntentIntegrator(MainActivity.this)
                            .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                            .setPrompt("Cihazın ekranındaki QR kodu çerçeveye al")
                            .setBeepEnabled(false)
                            .setOrientationLocked(false)
                            .setCaptureActivity(PortraitCaptureActivity.class)
                            .initiateScan();
                } catch (Throwable e) { Toast.makeText(MainActivity.this, "Kamera açılamadı.", Toast.LENGTH_SHORT).show(); }
            } });
        }
        @JavascriptInterface public void exit() { runOnUiThread(new Runnable() { @Override public void run() { finish(); } }); }
    }
}
