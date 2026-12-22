package com.stonedge.link;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

/** Desenha o ícone da barra de estado com a taxa (o sistema usa só o canal alfa: branco = visível). */
final class IconRenderer {
    private static final Paint p1 = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private static final Paint p2 = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);

    static {
        Typeface b = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        p1.setTypeface(b);
        p2.setTypeface(b);
        p1.setColor(0xFFFFFFFF);
        p2.setColor(0xFFFFFFFF);
        p1.setTextAlign(Paint.Align.CENTER);
        p2.setTextAlign(Paint.Align.CENTER);
    }

    private IconRenderer() {}

    static synchronized Bitmap render(String num, String unit) {
        int s = Math.max(48, Hud.dp(24));
        Bitmap bm = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        float max = s * 1.0f;

        p1.setTextScaleX(1f);
        p1.setTextSize(s * 0.64f);
        float w = p1.measureText(num);
        if (w > max) p1.setTextScaleX(max / w);
        c.drawText(num, s / 2f, s * 0.56f, p1);

        p2.setTextScaleX(1f);
        p2.setTextSize(s * 0.42f);
        float w2 = p2.measureText(unit);
        if (w2 > max) p2.setTextScaleX(max / w2);
        c.drawText(unit, s / 2f, s * 0.97f, p2);
        return bm;
    }
}
