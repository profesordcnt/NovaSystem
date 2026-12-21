package tv.nova.iptv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.journeyapps.barcodescanner.CaptureActivity;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;

/**
 * QR tarayıcı ekranı: dikey, siteyle aynı tema renkleri (site NovaApp.setTheme ile iletir),
 * yuvarlak köşeli çerçeve, tarama çizgisi, fener ve "kodu elle gir" düğmesi.
 */
public class PortraitCaptureActivity extends CaptureActivity {
    private int bg = 0xFF05070F, accent = 0xFF7C5CFF;
    private DecoratedBarcodeView scanner;
    private boolean torch = false;

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    private static int parse(String s, int def) {
        try { return s == null ? def : Color.parseColor(s); } catch (Throwable e) { return def; }
    }

    @Override
    protected DecoratedBarcodeView initializeContent() {
        SharedPreferences sp = getSharedPreferences("nova", Context.MODE_PRIVATE);
        bg = parse(sp.getString("themeBg", null), bg);
        accent = parse(sp.getString("themeAccent", null), accent);
        final int onBg = luminance(bg) > 0.55 ? 0xFF10131F : 0xFFF2F4FF;
        final int muted = (onBg & 0x00FFFFFF) | 0xB0000000;

        if (Build.VERSION.SDK_INT >= 21) { getWindow().setStatusBarColor(bg); getWindow().setNavigationBarColor(bg); }
        if (Build.VERSION.SDK_INT >= 23 && luminance(bg) > 0.55) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(bg);

        scanner = new DecoratedBarcodeView(this);
        try { scanner.getViewFinder().setVisibility(View.GONE); } catch (Throwable ignored) {}
        try { scanner.getStatusView().setVisibility(View.GONE); } catch (Throwable ignored) {}
        root.addView(scanner, new FrameLayout.LayoutParams(-1, -1));
        root.addView(new Overlay(this), new FrameLayout.LayoutParams(-1, -1));

        // Üst çubuk
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.VERTICAL);
        top.setBackgroundColor((bg & 0x00FFFFFF) | 0xE6000000);
        int sb = 0;
        int rid = getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (rid > 0) sb = getResources().getDimensionPixelSize(rid);
        top.setPadding((int) dp(8), sb + (int) dp(6), (int) dp(16), (int) dp(12));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText("‹"); back.setTextSize(34); back.setTextColor(onBg); back.setGravity(Gravity.CENTER);
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        row.addView(back, new LinearLayout.LayoutParams((int) dp(44), (int) dp(44)));
        TextView title = new TextView(this);
        title.setText("QR kodunu tara"); title.setTextSize(20); title.setTextColor(onBg); title.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(title);
        top.addView(row);
        TextView hint = new TextView(this);
        hint.setText("Giriş yapmak istediğin cihazda Nova'nın QR sayfasını aç, kodu çerçeveye al.");
        hint.setTextSize(14); hint.setTextColor(muted); hint.setPadding((int) dp(8), (int) dp(2), 0, 0);
        top.addView(hint);
        root.addView(top, new FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Alt çubuk: fener + elle gir
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        int nb = 0;
        int nid = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (nid > 0) nb = getResources().getDimensionPixelSize(nid);
        bottom.setPadding((int) dp(20), (int) dp(14), (int) dp(20), nb + (int) dp(20));
        bottom.setBackgroundColor((bg & 0x00FFFFFF) | 0xE6000000);

        final TextView flash = pill("Feneri aç", accent, 0xFFFFFFFF, true);
        flash.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            torch = !torch;
            try { if (torch) scanner.setTorchOn(); else scanner.setTorchOff(); } catch (Throwable ignored) {}
            ((TextView) v).setText(torch ? "Feneri kapat" : "Feneri aç");
        } });
        bottom.addView(flash, new LinearLayout.LayoutParams(-1, (int) dp(48)));
        TextView manual = pill("Kodu elle gireceğim", 0x00000000, onBg, false);
        manual.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, (int) dp(48));
        mlp.topMargin = (int) dp(8);
        bottom.addView(manual, mlp);
        root.addView(bottom, new FrameLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        setContentView(root);
        return scanner;
    }

    private TextView pill(String text, int fill, int color, boolean filled) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(15); t.setTypeface(Typeface.DEFAULT_BOLD); t.setTextColor(color); t.setGravity(Gravity.CENTER);
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(24));
        if (filled) d.setColor(fill); else { d.setColor(Color.TRANSPARENT); d.setStroke((int) dp(1), (color & 0x00FFFFFF) | 0x55000000); }
        t.setBackground(d);
        return t;
    }

    private static double luminance(int c) {
        return (0.2126 * Color.red(c) + 0.7152 * Color.green(c) + 0.0722 * Color.blue(c)) / 255.0;
    }

    /** Karartılmış arka plan + yuvarlak köşeli çerçeve + tema renginde köşeler ve süzülen tarama çizgisi. */
    private class Overlay extends View {
        private final Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG), corner = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final Path hole = new Path();
        private long t0 = System.currentTimeMillis();

        Overlay(Context c) {
            super(c);
            mask.setColor(0x99000000);
            corner.setColor(accent); corner.setStyle(Paint.Style.STROKE); corner.setStrokeWidth(dp(5)); corner.setStrokeCap(Paint.Cap.ROUND);
            line.setColor(accent);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            float side = Math.min(w * 0.72f, h * 0.45f);
            float l = (w - side) / 2f, tp = (h - side) / 2f - dp(10);
            box.set(l, tp, l + side, tp + side);
            float r = dp(24);
            hole.reset(); hole.addRect(0, 0, w, h, Path.Direction.CW); hole.addRoundRect(box, r, r, Path.Direction.CCW);
            cv.drawPath(hole, mask);
            float a = dp(34);
            // dört köşe
            drawCorner(cv, box.left, box.top, a, r, 1, 1);
            drawCorner(cv, box.right, box.top, a, r, -1, 1);
            drawCorner(cv, box.left, box.bottom, a, r, 1, -1);
            drawCorner(cv, box.right, box.bottom, a, r, -1, -1);
            // tarama çizgisi
            float p = ((System.currentTimeMillis() - t0) % 2200) / 2200f;
            float tri = p < 0.5f ? p * 2 : (1 - p) * 2;
            float y = box.top + dp(16) + (side - dp(32)) * tri;
            line.setAlpha(200);
            cv.drawRoundRect(box.left + dp(18), y - dp(1.5f), box.right - dp(18), y + dp(1.5f), dp(2), dp(2), line);
            postInvalidateOnAnimation();
        }

        private void drawCorner(Canvas cv, float x, float y, float a, float r, int sx, int sy) {
            Path p = new Path();
            p.moveTo(x, y + sy * (r + a));
            p.lineTo(x, y + sy * r);
            p.quadTo(x, y, x + sx * r, y);
            p.lineTo(x + sx * (r + a), y);
            cv.drawPath(p, corner);
        }
    }
}
