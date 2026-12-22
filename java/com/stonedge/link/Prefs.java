package com.stonedge.link;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    private Prefs() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    /** Intervalo de atualização em ms (barra de estado e ecrã). */
    static int refresh(Context c) { return sp(c).getInt("refresh", 1000); }
    static void setRefresh(Context c, int ms) { sp(c).edit().putInt("refresh", ms).apply(); }

    static boolean bits(Context c) { return sp(c).getBoolean("bits", true); }
    static void setBits(Context c, boolean b) { sp(c).edit().putBoolean("bits", b).apply(); }

    /** Dia do mês em que começa o ciclo de faturação (1–28). */
    static int cycleDay(Context c) { return sp(c).getInt("cycle", 1); }
    static void setCycleDay(Context c, int d) { sp(c).edit().putInt("cycle", Math.max(1, Math.min(28, d))).apply(); }
}
