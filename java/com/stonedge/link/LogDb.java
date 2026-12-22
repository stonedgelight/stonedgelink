package com.stonedge.link;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** Registo próprio da app, por minuto: bytes móveis, hotspot e picos de taxa. Guarda 120 dias. */
final class LogDb extends SQLiteOpenHelper {
    private static LogDb sI;
    private int adds;

    static synchronized LogDb get(Context c) {
        if (sI == null) sI = new LogDb(c.getApplicationContext());
        return sI;
    }

    private LogDb(Context c) {
        super(c, "registo.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE m (t INTEGER PRIMARY KEY, mrx INTEGER, mtx INTEGER, hout INTEGER, hin INTEGER, pdown REAL, pup REAL, nt TEXT)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int o, int n) {}

    void add(long minuteMs, long rx, long tx, long ho, long hi, double pd, double pu, String nt) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            db.execSQL("INSERT INTO m(t,mrx,mtx,hout,hin,pdown,pup,nt) VALUES(?,?,?,?,?,?,?,?) "
                    + "ON CONFLICT(t) DO UPDATE SET mrx=mrx+excluded.mrx, mtx=mtx+excluded.mtx, "
                    + "hout=hout+excluded.hout, hin=hin+excluded.hin, pdown=MAX(pdown,excluded.pdown), "
                    + "pup=MAX(pup,excluded.pup), nt=excluded.nt",
                    new Object[]{minuteMs, rx, tx, ho, hi, pd, pu, nt});
            if (++adds % 720 == 1)
                db.delete("m", "t<?", new String[]{String.valueOf(System.currentTimeMillis() - 120L * 86400000L)});
        } catch (Exception ignored) {}
    }

    /** Últimas 24 h, por minuto, em bytes/s médios: [0]=down móvel, [1]=up móvel, [2]=hotspot para clientes. */
    float[][] last24h(long now) {
        float[][] r = new float[3][1440];
        long start = (now / 60000L - 1439) * 60000L;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT t,mrx,mtx,hout FROM m WHERE t>=?", new String[]{String.valueOf(start)})) {
            while (c.moveToNext()) {
                int i = (int) ((c.getLong(0) - start) / 60000L);
                if (i < 0 || i >= 1440) continue;
                r[0][i] = c.getLong(1) / 60f;
                r[1][i] = c.getLong(2) / 60f;
                r[2][i] = c.getLong(3) / 60f;
            }
        } catch (Exception ignored) {}
        return r;
    }

    /** {pico down, pico up} em bytes/s desde 'since'. */
    double[] peaks(long since) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT MAX(pdown), MAX(pup) FROM m WHERE t>=?", new String[]{String.valueOf(since)})) {
            if (c.moveToFirst()) return new double[]{c.getDouble(0), c.getDouble(1)};
        } catch (Exception ignored) {}
        return new double[]{0, 0};
    }

    long first() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT MIN(t) FROM m", null)) {
            if (c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) {}
        return 0;
    }
}
