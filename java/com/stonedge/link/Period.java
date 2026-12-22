package com.stonedge.link;

import java.util.Calendar;

/** Limites de dias e de ciclos mensais na hora local. */
final class Period {
    private Period() {}

    static long dayStart(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** Inícios dos últimos n dias (o mais antigo primeiro; o último é hoje). */
    static long[] days(int n, long now) {
        long[] r = new long[n];
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dayStart(now));
        for (int i = n - 1; i >= 0; i--) {
            r[i] = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, -1);
        }
        return r;
    }

    static long cycleStart(long t, int day) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dayStart(t));
        c.set(Calendar.DAY_OF_MONTH, Math.min(day, c.getActualMaximum(Calendar.DAY_OF_MONTH)));
        if (c.getTimeInMillis() > t) {
            c.add(Calendar.MONTH, -1);
            c.set(Calendar.DAY_OF_MONTH, Math.min(day, c.getActualMaximum(Calendar.DAY_OF_MONTH)));
        }
        return c.getTimeInMillis();
    }

    /** Inícios dos últimos n ciclos mensais (o mais antigo primeiro; o último é o atual). */
    static long[] cycles(int n, long now, int day) {
        long[] r = new long[n];
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(cycleStart(now, day));
        for (int i = n - 1; i >= 0; i--) {
            r[i] = c.getTimeInMillis();
            c.set(Calendar.DAY_OF_MONTH, 1);
            c.add(Calendar.MONTH, -1);
            c.set(Calendar.DAY_OF_MONTH, Math.min(day, c.getActualMaximum(Calendar.DAY_OF_MONTH)));
        }
        return r;
    }
}
