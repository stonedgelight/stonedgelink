package com.stonedge.link;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

/** Paleta, tipos de letra e fundos do tema futurista azul. */
final class Hud {
    static final int BG_TOP = 0xFF020B2E, BG_MID = 0xFF041A4F, BG_BOT = 0xFF062C78;
    static final int CYAN = 0xFF00E5FF, BLUE = 0xFF2F7BFF, MAG = 0xFFFF4FD8, LIME = 0xFF5CFFB0, AMBER = 0xFFFFC34D, RED = 0xFFFF5C7A;
    static final int TXT = 0xFFE8F4FF, DIM = 0xFF8EB0E0, FAINT = 0xFF5677B3, TRACK = 0xFF13336F;

    static Typeface COND, COND_B, MONO_B, LIGHT;
    static float density = 3f;

    private Hud() {}

    static void init(Context c) {
        density = c.getResources().getDisplayMetrics().density;
        if (COND == null) {
            COND = Typeface.create("sans-serif-condensed", Typeface.NORMAL);
            COND_B = Typeface.create("sans-serif-condensed", Typeface.BOLD);
            MONO_B = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
        }
    }

    static int dp(float v) { return Math.round(v * density); }
    static float dpf(float v) { return v * density; }
    static int a(int color, int alpha) { return (color & 0x00FFFFFF) | (alpha << 24); }

    static int genColor(int gen) {
        switch (gen) {
            case 5: return CYAN;
            case 4: return BLUE;
            case 3: return AMBER;
            case 2: return RED;
            default: return FAINT;
        }
    }

    static GradientDrawable chipBg(boolean sel, int accent) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dpf(14));
        g.setColor(sel ? a(accent, 46) : a(BLUE, 22));
        g.setStroke(Math.max(1, dp(1)), sel ? accent : a(BLUE, 110));
        return g;
    }

    /** Painel com gradiente translúcido, contorno fino e marcas de canto em néon. */
    static final class Panel extends Drawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final int accent;

        Panel(int accent) {
            this.accent = accent;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Math.max(1f, dpf(1)));
            stroke.setColor(a(BLUE, 120));
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(dpf(2.5f));
            mark.setStrokeCap(Paint.Cap.ROUND);
            mark.setColor(accent);
        }

        @Override protected void onBoundsChange(Rect b) {
            fill.setShader(new LinearGradient(0, b.top, 0, b.bottom, 0xD00D2B72, 0xD0061A4C, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float in = dpf(1), rad = dpf(16);
            r.set(b.left + in, b.top + in, b.right - in, b.bottom - in);
            c.drawRoundRect(r, rad, rad, fill);
            c.drawRoundRect(r, rad, rad, stroke);
            float L = dpf(34);
            c.drawLine(r.left + rad, r.top, r.left + rad + L, r.top, mark);
            mark.setAlpha(150);
            c.drawLine(r.right - rad - L * 0.5f, r.bottom, r.right - rad, r.bottom, mark);
            mark.setAlpha(255);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Fundo da app: azul profundo em gradiente, grelha subtil e brilho radial. */
    static final class Bg extends Drawable {
        private final Paint g = new Paint();
        private final Paint grid = new Paint();
        private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glow2 = new Paint(Paint.ANTI_ALIAS_FLAG);

        Bg() {
            grid.setColor(a(BLUE, 20));
            grid.setStrokeWidth(1);
        }

        @Override protected void onBoundsChange(Rect b) {
            g.setShader(new LinearGradient(0, b.top, 0, b.bottom, new int[]{BG_TOP, BG_MID, BG_BOT}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            float r = Math.max(b.width(), 1) * 0.9f;
            glow.setShader(new RadialGradient(b.width() * 0.85f, b.height() * 0.05f, r, a(CYAN, 40), 0x00000000, Shader.TileMode.CLAMP));
            glow2.setShader(new RadialGradient(b.width() * 0.1f, b.height() * 0.9f, r, a(MAG, 22), 0x00000000, Shader.TileMode.CLAMP));
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            c.drawRect(b, g);
            float step = dpf(28);
            for (float x = b.left; x < b.right; x += step) c.drawLine(x, b.top, x, b.bottom, grid);
            for (float y = b.top; y < b.bottom; y += step) c.drawLine(b.left, y, b.right, y, grid);
            c.drawRect(b, glow);
            c.drawRect(b, glow2);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /** Ícone de recurso para UIDs sem app (hotspot, sistema): círculo com sigla. */
    static final class Badge extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String s;
        private final int color;

        Badge(String s, int color) {
            this.s = s;
            this.color = color;
            t.setTextAlign(Paint.Align.CENTER);
            t.setColor(color);
            t.setTypeface(COND_B);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float cx = b.exactCenterX(), cy = b.exactCenterY(), r = Math.min(b.width(), b.height()) / 2f - dpf(1);
            p.setStyle(Paint.Style.FILL);
            p.setColor(a(color, 40));
            c.drawCircle(cx, cy, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dpf(1.5f));
            p.setColor(color);
            c.drawCircle(cx, cy, r, p);
            t.setTextSize(r * (s.length() > 2 ? 0.7f : 0.9f));
            c.drawText(s, cx, cy - (t.descent() + t.ascent()) / 2, t);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
