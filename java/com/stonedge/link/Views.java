package com.stonedge.link;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.MotionEvent;
import android.view.View;

/** Vistas desenhadas à mão: mostrador, gráfico ao vivo, barras, medidor e barras de sinal. */
final class Views {
    private Views() {}

    /** Arredonda para cima para 1, 2, 2,5 ou 5 × 10^k na unidade de apresentação (bits ou bytes). */
    static double niceRate(double bps) {
        double f = Fmt.bits ? 8 : 1;
        double v = Math.max(bps * f, 8000);
        double mag = Math.pow(10, Math.floor(Math.log10(v)));
        double[] st = {1, 2, 2.5, 5, 10};
        for (double s : st) if (v <= s * mag) return s * mag / f;
        return 10 * mag / f;
    }

    static double niceBytes(double b) {
        double v = Math.max(b, 1000);
        double mag = Math.pow(10, Math.floor(Math.log10(v)));
        double[] st = {1, 2, 2.5, 5, 10};
        for (double s : st) if (v <= s * mag) return s * mag;
        return 10 * mag;
    }

    // ------------------------------------------------------------------ mostrador
    static final class Gauge extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG),
                glow = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG),
                tNum = new Paint(Paint.ANTI_ALIAS_FLAG), tUnit = new Paint(Paint.ANTI_ALIAS_FLAG),
                tCap = new Paint(Paint.ANTI_ALIAS_FLAG), tSub = new Paint(Paint.ANTI_ALIAS_FLAG),
                dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private float target, shown;
        private String num = "0", unit = "Mbit/s", caption = "DOWNLOAD MÓVEL", sub = "", maxLabel = "";
        private int subColor = Hud.DIM;
        private float lastCx = -1;

        Gauge(Context c) {
            super(c);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeCap(Paint.Cap.ROUND);
            track.setColor(Hud.TRACK);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeCap(Paint.Cap.ROUND);
            glow.setStyle(Paint.Style.STROKE);
            glow.setStrokeCap(Paint.Cap.ROUND);
            glow.setColor(Hud.a(Hud.CYAN, 50));
            tick.setStrokeCap(Paint.Cap.ROUND);
            tNum.setColor(Hud.TXT);
            tNum.setTypeface(Hud.MONO_B);
            tNum.setTextAlign(Paint.Align.CENTER);
            tUnit.setColor(Hud.CYAN);
            tUnit.setTypeface(Hud.COND_B);
            tUnit.setTextAlign(Paint.Align.CENTER);
            tCap.setColor(Hud.DIM);
            tCap.setTypeface(Hud.COND_B);
            tCap.setTextAlign(Paint.Align.CENTER);
            tCap.setLetterSpacing(0.18f);
            tSub.setTypeface(Hud.COND);
            tSub.setTextAlign(Paint.Align.CENTER);
            dot.setColor(0xFFFFFFFF);
        }

        void set(double value, double max, String sub, int subColor, String maxLabel) {
            String[] p = Fmt.rateParts(value);
            num = p[0];
            unit = p[1];
            this.sub = sub;
            this.subColor = subColor;
            this.maxLabel = maxLabel;
            target = (float) (max > 0 ? Math.min(1.0, value / max) : 0);
            invalidate();
        }

        void setCaption(String c) { caption = c; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), pad = Hud.dpf(16);
            float r = Math.min(w / 2f - pad, (h - pad - Hud.dpf(4)) / 1.93f);
            float cx = w / 2f, cy = pad + r;
            float sw = Hud.dpf(12);
            oval.set(cx - r, cy - r, cx + r, cy + r);
            if (cx != lastCx) {
                SweepGradient sg = new SweepGradient(cx, cy, new int[]{Hud.BLUE, Hud.CYAN, Hud.MAG, Hud.BLUE},
                        new float[]{0f, 0.45f, 0.75f, 1f});
                Matrix m = new Matrix();
                m.setRotate(135, cx, cy);
                sg.setLocalMatrix(m);
                arc.setShader(sg);
                lastCx = cx;
            }
            // marcas
            for (int i = 0; i <= 54; i++) {
                double ang = Math.toRadians(135 + 270.0 * i / 54);
                boolean big = i % 6 == 0;
                float r1 = r + sw * 0.9f, r2 = r1 + (big ? Hud.dpf(7) : Hud.dpf(3.5f));
                tick.setStrokeWidth(big ? Hud.dpf(1.6f) : Hud.dpf(1));
                tick.setColor(i / 54f <= shown ? Hud.a(Hud.CYAN, big ? 230 : 150) : Hud.a(Hud.BLUE, big ? 140 : 80));
                c.drawLine(cx + (float) Math.cos(ang) * r1, cy + (float) Math.sin(ang) * r1,
                        cx + (float) Math.cos(ang) * r2, cy + (float) Math.sin(ang) * r2, tick);
            }
            track.setStrokeWidth(sw);
            c.drawArc(oval, 135, 270, false, track);
            float sweep = Math.max(0.5f, 270 * shown);
            glow.setStrokeWidth(sw * 2.2f);
            c.drawArc(oval, 135, sweep, false, glow);
            arc.setStrokeWidth(sw);
            c.drawArc(oval, 135, sweep, false, arc);
            double ea = Math.toRadians(135 + sweep);
            float ex = cx + (float) Math.cos(ea) * r, ey = cy + (float) Math.sin(ea) * r;
            dot.setColor(Hud.a(Hud.CYAN, 90));
            c.drawCircle(ex, ey, sw * 0.95f, dot);
            dot.setColor(0xFFFFFFFF);
            c.drawCircle(ex, ey, sw * 0.38f, dot);

            tCap.setTextSize(r * 0.095f);
            c.drawText(caption, cx, cy - r * 0.42f, tCap);
            tNum.setTextSize(r * 0.40f);
            float nw = tNum.measureText(num);
            tNum.setTextScaleX(nw > r * 1.4f ? r * 1.4f / nw : 1f);
            c.drawText(num, cx, cy + r * 0.13f, tNum);
            tNum.setTextScaleX(1f);
            tUnit.setTextSize(r * 0.13f);
            c.drawText(unit, cx, cy + r * 0.33f, tUnit);
            tSub.setTextSize(r * 0.105f);
            tSub.setColor(subColor);
            c.drawText(sub, cx, cy + r * 0.60f, tSub);
            tSub.setColor(Hud.FAINT);
            tSub.setTextSize(r * 0.085f);
            c.drawText("0", cx - r * 0.72f, cy + r * 0.92f, tSub);
            c.drawText(maxLabel, cx + r * 0.72f, cy + r * 0.92f, tSub);

            float d = target - shown;
            if (Math.abs(d) > 0.002f) {
                shown += d * 0.28f;
                postInvalidateOnAnimation();
            } else shown = target;
        }
    }

    // ------------------------------------------------------------------ gráfico
    static final class Graph extends View {
        private float[][] data = new float[0][0];
        private int n, cap = 2;
        private int[] colors = {Hud.CYAN};
        private boolean[] fill = {true};
        private String[] xl;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), area = new Paint(Paint.ANTI_ALIAS_FLAG),
                grid = new Paint(), lab = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int lastH = -1;

        Graph(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(Hud.dpf(1.8f));
            grid.setColor(Hud.a(Hud.BLUE, 55));
            grid.setStrokeWidth(1);
            lab.setColor(Hud.FAINT);
            lab.setTypeface(Hud.COND);
            lab.setTextSize(Hud.dpf(9.5f));
        }

        void style(int[] colors, boolean[] fill, String[] xLabels) {
            this.colors = colors;
            this.fill = fill;
            this.xl = xLabels;
            lastH = -1;
        }

        void set(float[][] d, int n, int cap) {
            data = d;
            this.n = n;
            this.cap = Math.max(2, cap);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float left = Hud.dpf(2), right = w - Hud.dpf(58), top = Hud.dpf(8), bottom = h - (xl != null ? Hud.dpf(16) : Hud.dpf(4));
            double max = 0;
            for (int s = 0; s < data.length && s < colors.length; s++)
                for (int k = 0; k < n; k++) max = Math.max(max, data[s][k]);
            double nice = niceRate(max * 1.08);
            lab.setTextAlign(Paint.Align.LEFT);
            for (int g = 0; g <= 4; g++) {
                float y = bottom - (bottom - top) * g / 4f;
                c.drawLine(left, y, right, y, grid);
                if (g > 0) c.drawText(Fmt.rate(nice * g / 4), right + Hud.dpf(4), y + Hud.dpf(3.5f), lab);
            }
            if (xl != null) {
                lab.setTextAlign(Paint.Align.LEFT);
                c.drawText(xl[0], left, h - Hud.dpf(3), lab);
                lab.setTextAlign(Paint.Align.CENTER);
                c.drawText(xl[1], (left + right) / 2, h - Hud.dpf(3), lab);
                lab.setTextAlign(Paint.Align.RIGHT);
                c.drawText(xl[2], right, h - Hud.dpf(3), lab);
            }
            if (n < 2) return;
            float step = (right - left) / (cap - 1);
            for (int s = Math.min(data.length, colors.length) - 1; s >= 0; s--) {
                path.reset();
                for (int k = 0; k < n; k++) {
                    float x = right - (n - 1 - k) * step;
                    float y = bottom - (float) (data[s][k] / nice) * (bottom - top);
                    if (k == 0) path.moveTo(x, y); else path.lineTo(x, y);
                }
                if (fill[s]) {
                    if (lastH != (int) h) {
                        area.setShader(new LinearGradient(0, top, 0, bottom, Hud.a(colors[s], 110), Hud.a(colors[s], 0), Shader.TileMode.CLAMP));
                    }
                    Path a = new Path(path);
                    a.lineTo(right, bottom);
                    a.lineTo(right - (n - 1) * step, bottom);
                    a.close();
                    c.drawPath(a, area);
                }
                line.setColor(colors[s]);
                c.drawPath(path, line);
            }
            lastH = (int) h;
        }
    }

    // ------------------------------------------------------------------ barras
    interface OnSelect { void onSelect(int i); }

    static final class Bars extends View {
        private long[] a = new long[0], b = new long[0];
        private String[] labels = new String[0];
        private int every = 5, sel = -1;
        private int colA = Hud.CYAN, colB = Hud.MAG;
        private OnSelect l;
        private final Paint pa = new Paint(Paint.ANTI_ALIAS_FLAG), pb = new Paint(Paint.ANTI_ALIAS_FLAG),
                hi = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(), lab = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rr = new RectF();
        private float left, slot;

        Bars(Context c) {
            super(c);
            grid.setColor(Hud.a(Hud.BLUE, 55));
            lab.setColor(Hud.FAINT);
            lab.setTypeface(Hud.COND);
            lab.setTextSize(Hud.dpf(9.5f));
            hi.setColor(Hud.a(Hud.CYAN, 34));
        }

        void colors(int ca, int cb) { colA = ca; colB = cb; invalidate(); }
        void listener(OnSelect l) { this.l = l; }

        void set(long[] a, long[] b, String[] labels, int every) {
            this.a = a; this.b = b; this.labels = labels; this.every = Math.max(1, every);
            if (sel >= a.length) sel = a.length - 1;
            invalidate();
        }

        void select(int i) { sel = i; invalidate(); }
        int selected() { return sel; }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (a.length == 0) return false;
            if (e.getAction() == MotionEvent.ACTION_DOWN && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            int i = (int) ((e.getX() - left) / slot);
            i = Math.max(0, Math.min(a.length - 1, i));
            if (i != sel) {
                sel = i;
                invalidate();
                if (l != null) l.onSelect(i);
            }
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
            }
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            int n = a.length;
            float w = getWidth(), h = getHeight();
            left = Hud.dpf(2);
            float right = w - Hud.dpf(2), top = Hud.dpf(16), bottom = h - Hud.dpf(16);
            slot = n > 0 ? (right - left) / n : 1;
            long max = 0;
            for (int i = 0; i < n; i++) max = Math.max(max, a[i] + (b.length > i ? b[i] : 0));
            double nice = niceBytes(max * 1.05);
            for (int g = 0; g <= 2; g++) {
                float y = bottom - (bottom - top) * g / 2f;
                c.drawLine(left, y, right, y, grid);
            }
            lab.setTextAlign(Paint.Align.LEFT);
            c.drawText(Fmt.bytes((long) nice), left, top - Hud.dpf(4), lab);
            for (int i = 0; i < n; i++) {
                float x0 = left + i * slot + slot * 0.16f, x1 = left + (i + 1) * slot - slot * 0.16f;
                if (i == sel) c.drawRect(left + i * slot, top, left + (i + 1) * slot, bottom, hi);
                float ha = (float) (a[i] / nice) * (bottom - top);
                float hb = (float) ((b.length > i ? b[i] : 0) / nice) * (bottom - top);
                int alpha = i == sel ? 255 : 175;
                pa.setColor(Hud.a(colA, alpha));
                pb.setColor(Hud.a(colB, alpha));
                float rad = Math.min(Hud.dpf(3), (x1 - x0) / 2);
                if (ha > 0.5f) { rr.set(x0, bottom - ha, x1, bottom); c.drawRoundRect(rr, rad, rad, pa); }
                if (hb > 0.5f) { rr.set(x0, bottom - ha - hb, x1, bottom - ha - Hud.dpf(1)); c.drawRoundRect(rr, rad, rad, pb); }
                boolean show = (n - 1 - i) % every == 0 || i == sel;
                if (show && i < labels.length) {
                    lab.setTextAlign(Paint.Align.CENTER);
                    lab.setColor(i == sel ? Hud.CYAN : Hud.FAINT);
                    c.drawText(labels[i], (x0 + x1) / 2, h - Hud.dpf(3), lab);
                    lab.setColor(Hud.FAINT);
                }
            }
        }
    }

    // ------------------------------------------------------------------ medidor horizontal
    static final class Meter extends View {
        private float f, marker = -1;
        private int color = Hud.CYAN;
        private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG), p = new Paint(Paint.ANTI_ALIAS_FLAG), m = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Meter(Context c) {
            super(c);
            t.setColor(Hud.TRACK);
            m.setColor(0xFFFFFFFF);
            m.setStrokeWidth(Hud.dpf(2));
        }

        void set(float f, float marker, int color) {
            this.f = Math.max(0, Math.min(1, f));
            this.marker = marker;
            this.color = color;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = h / 2;
            r.set(0, 0, w, h);
            c.drawRoundRect(r, rad, rad, t);
            if (f > 0) {
                float fw = Math.max(h, w * f);
                p.setShader(new LinearGradient(0, 0, fw, 0, Hud.a(color, 120), color, Shader.TileMode.CLAMP));
                r.set(0, 0, fw, h);
                c.drawRoundRect(r, rad, rad, p);
            }
            if (marker >= 0 && marker <= 1) {
                float x = Math.max(1, Math.min(w - 1, w * marker));
                c.drawLine(x, -h * 0.4f, x, h * 1.4f, m);
            }
        }
    }

    // ------------------------------------------------------------------ barras de sinal
    static final class Signal extends View {
        private int level = -1;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Signal(Context c) { super(c); }

        void set(int level) {
            if (level != this.level) { this.level = level; invalidate(); }
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), gap = Hud.dpf(3);
            float bw = (w - gap * 3) / 4;
            int col = level >= 4 ? Hud.CYAN : level == 3 ? Hud.LIME : level == 2 ? Hud.AMBER : Hud.RED;
            for (int i = 0; i < 4; i++) {
                float bh = h * (0.3f + 0.7f * (i + 1) / 4f);
                r.set(i * (bw + gap), h - bh, i * (bw + gap) + bw, h);
                p.setColor(i < level ? col : Hud.a(Hud.BLUE, 70));
                c.drawRoundRect(r, Hud.dpf(2), Hud.dpf(2), p);
            }
        }
    }
}
