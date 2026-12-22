package com.stonedge.link;

import android.app.AppOpsManager;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Process;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Consultas ao registo interno do Android (NetworkStatsService): guarda ~90 dias, mesmo antes da instalação da app. */
final class UsageRepo {
    static final int UID_TETHERING = NetworkStats.Bucket.UID_TETHERING;
    static final int UID_REMOVED = NetworkStats.Bucket.UID_REMOVED;

    static final class App {
        int uid;
        String name, pkg;
        Drawable icon;
        long rx, tx;
        long total() { return rx + tx; }
    }

    private static final Map<Integer, App> labels = new ConcurrentHashMap<>();

    private UsageRepo() {}

    static boolean hasAccess(Context c) {
        try {
            AppOpsManager ao = c.getSystemService(AppOpsManager.class);
            int m = ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            if (m == AppOpsManager.MODE_DEFAULT)
                return c.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED;
            return m == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    private static NetworkStatsManager nsm(Context c) {
        return c.getSystemService(NetworkStatsManager.class);
    }

    /** {rx, tx} do aparelho inteiro no intervalo, ou null sem acesso. */
    static long[] device(Context c, int type, long s, long e) {
        try {
            NetworkStats.Bucket b = nsm(c).querySummaryForDevice(type, null, s, e);
            if (b == null) return new long[]{0, 0};
            return new long[]{b.getRxBytes(), b.getTxBytes()};
        } catch (Exception ex) {
            return null;
        }
    }

    /**
     * {rx, tx} de um UID no intervalo, pelo resumo (inclui o bloco de 2 h em curso; o queryDetailsForUid
     * do Android 13 só devolve blocos completos e deixava "hoje" a zero).
     */
    static long[] uid(Context c, int type, int uid, long s, long e) {
        NetworkStats ns = null;
        try {
            ns = nsm(c).querySummary(type, null, s, e);
            NetworkStats.Bucket b = new NetworkStats.Bucket();
            long rx = 0, tx = 0;
            while (ns.hasNextBucket()) {
                ns.getNextBucket(b);
                if (b.getUid() != uid) continue;
                rx += b.getRxBytes();
                tx += b.getTxBytes();
            }
            return new long[]{rx, tx};
        } catch (Exception ex) {
            return null;
        } finally {
            if (ns != null) ns.close();
        }
    }

    /** {rx, tx} de um UID só com blocos completos (histórico). */
    static long[] uidDetails(Context c, int type, int uid, long s, long e) {
        NetworkStats ns = null;
        try {
            ns = nsm(c).queryDetailsForUid(type, null, s, e, uid);
            NetworkStats.Bucket b = new NetworkStats.Bucket();
            long rx = 0, tx = 0;
            while (ns.hasNextBucket()) {
                ns.getNextBucket(b);
                rx += b.getRxBytes();
                tx += b.getTxBytes();
            }
            return new long[]{rx, tx};
        } catch (Exception ex) {
            return null;
        } finally {
            if (ns != null) ns.close();
        }
    }

    /** Totais diários de um UID: out[0]=rx[], out[1]=tx[] para os dias que começam em starts[]. */
    static long[][] uidDaily(Context c, int type, int uid, long[] starts, long end) {
        int n = starts.length;
        long[][] out = new long[2][n];
        NetworkStats ns = null;
        try {
            ns = nsm(c).queryDetailsForUid(type, null, starts[0], end, uid);
            NetworkStats.Bucket b = new NetworkStats.Bucket();
            while (ns.hasNextBucket()) {
                ns.getNextBucket(b);
                long mid = (b.getStartTimeStamp() + b.getEndTimeStamp()) / 2;
                int idx = -1;
                for (int i = n - 1; i >= 0; i--) if (mid >= starts[i]) { idx = i; break; }
                if (idx < 0) continue;
                out[0][idx] += b.getRxBytes();
                out[1][idx] += b.getTxBytes();
            }
            // o último dia (hoje) tem o bloco em curso: usa o resumo
            long[] today = uid(c, type, uid, starts[n - 1], end);
            if (today != null) { out[0][n - 1] = today[0]; out[1][n - 1] = today[1]; }
            return out;
        } catch (Exception ex) {
            return null;
        } finally {
            if (ns != null) ns.close();
        }
    }

    /** Consumo por app (UID) no intervalo, ordenado do maior para o menor. */
    static List<App> perApp(Context c, int type, long s, long e) {
        HashMap<Integer, long[]> m = new HashMap<>();
        NetworkStats ns = null;
        try {
            ns = nsm(c).querySummary(type, null, s, e);
            NetworkStats.Bucket b = new NetworkStats.Bucket();
            while (ns.hasNextBucket()) {
                ns.getNextBucket(b);
                long[] v = m.get(b.getUid());
                if (v == null) { v = new long[2]; m.put(b.getUid(), v); }
                v[0] += b.getRxBytes();
                v[1] += b.getTxBytes();
            }
        } catch (Exception ex) {
            return null;
        } finally {
            if (ns != null) ns.close();
        }
        ArrayList<App> r = new ArrayList<>();
        for (Map.Entry<Integer, long[]> en : m.entrySet()) {
            long[] v = en.getValue();
            if (v[0] + v[1] == 0) continue;
            App base = resolve(c, en.getKey());
            App a = new App();
            a.uid = base.uid; a.name = base.name; a.pkg = base.pkg; a.icon = base.icon;
            a.rx = v[0]; a.tx = v[1];
            r.add(a);
        }
        Collections.sort(r, (x, y) -> Long.compare(y.total(), x.total()));
        return r;
    }

    static App resolve(Context c, int uid) {
        App cached = labels.get(uid);
        if (cached != null) return cached;
        App a = new App();
        a.uid = uid;
        PackageManager pm = c.getPackageManager();
        switch (uid) {
            case UID_TETHERING: a.name = "Hotspot / ancoragem"; break;
            case UID_REMOVED: a.name = "Apps desinstaladas"; break;
            case 0: a.name = "Kernel / root"; break;
            case 1000: a.name = "Sistema Android"; break;
            case 1013: a.name = "Servidor multimédia"; break;
            case 1019: a.name = "DRM"; break;
            case 1021: a.name = "GPS"; break;
            case 1051: a.name = "DNS do sistema"; break;
            case 1073: a.name = "Pilha de rede"; break;
            default: break;
        }
        if (a.name == null) {
            int user = uid / 100000;
            String[] pk = null;
            try { pk = pm.getPackagesForUid(uid); } catch (Exception ignored) {}
            if ((pk == null || pk.length == 0) && user > 0) {
                try { pk = pm.getPackagesForUid(uid % 100000); } catch (Exception ignored) {}
            }
            if (pk != null && pk.length > 0) {
                String best = null;
                Drawable icon = null;
                for (String p : pk) {
                    try {
                        ApplicationInfo ai = pm.getApplicationInfo(p, 0);
                        String l = pm.getApplicationLabel(ai).toString();
                        if (best == null) { best = l; a.pkg = p; icon = pm.getApplicationIcon(ai); }
                    } catch (Exception ignored) {}
                }
                a.name = best != null ? best : pk[0];
                if (pk.length > 1) a.name += " (+" + (pk.length - 1) + ")";
                a.icon = icon;
                if (user == 999) a.name += " · dupla";
                else if (user > 0) a.name += " · perfil " + user;
            } else {
                a.name = "UID " + uid;
            }
        }
        labels.put(uid, a);
        return a;
    }

    /** Procura (por bissecção) o primeiro dia com dados no registo do Android, até 400 dias atrás. */
    static long earliest(Context c, int type, long now) {
        long day = 86400000L;
        long lo = Period.dayStart(now - 400 * day), hi = Period.dayStart(now);
        long[] all = device(c, type, lo, now);
        if (all == null || all[0] + all[1] == 0) return 0;
        while (hi - lo > day) {
            long mid = Period.dayStart(lo + (hi - lo) / 2);
            if (mid <= lo) break;
            long[] v = device(c, type, lo, mid);
            if (v != null && v[0] + v[1] > 0) hi = mid; else lo = mid;
        }
        return lo;
    }
}
