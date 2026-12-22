package com.stonedge.link;

import android.os.IBinder;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Contadores do tráfego do hotspot que o Android acelera por BPF (tethering offload).
 * Esse tráfego não passa pelos contadores normais das interfaces; só aparece no mapa BPF do serviço "tethering".
 * Precisa da permissão DUMP (concedida por ADB). Sem ela, read() devolve false e a app usa só as interfaces.
 */
final class TetherBpf {
    volatile boolean ok;
    volatile String error = "";
    /** Valores acumulados: "Forwarding stats" (o que o sistema já contabilizou) e "BPF stats" (mapa vivo). */
    long fwdRx, fwdTx, liveRx, liveTx;
    /** Clientes com fluxos usados há menos de 60 s: IP -> nº de fluxos. */
    volatile Map<String, Integer> clients = new LinkedHashMap<>();
    volatile long clientsAt;

    private static final Pattern TETHERED = Pattern.compile("(?m)^\\s+(\\S+) - TetheredState");
    /** Interfaces em partilha segundo o serviço (ex.: wlan1, rndis0). */
    volatile List<String> tethered = new ArrayList<>();

    private IBinder binder;
    private long nextTry;
    private int fails;
    private final ExecutorService rd = Executors.newSingleThreadExecutor();
    private static final Pattern RX = Pattern.compile("(?:rxBytes|rxb)[:=]\\s*(\\d+)");
    private static final Pattern TX = Pattern.compile("(?:txBytes|txb)[:=]\\s*(\\d+)");

    private IBinder binder() {
        if (binder != null && binder.isBinderAlive()) return binder;
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Method m = sm.getMethod("getService", String.class);
            binder = (IBinder) m.invoke(null, "tethering");
        } catch (Throwable t) {
            binder = null;
            error = "ServiceManager: " + t;
        }
        return binder;
    }

    String dump(String[] args) {
        IBinder b = binder();
        if (b == null) return null;
        ParcelFileDescriptor[] p = null;
        try {
            p = ParcelFileDescriptor.createPipe();
            final ParcelFileDescriptor r = p[0];
            Future<String> f = rd.submit(() -> {
                try (InputStream in = new FileInputStream(r.getFileDescriptor())) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream(16384);
                    byte[] buf = new byte[8192];
                    int k;
                    while ((k = in.read(buf)) > 0) {
                        bo.write(buf, 0, k);
                        if (bo.size() > 2_000_000) break;
                    }
                    return bo.toString(StandardCharsets.UTF_8.name());
                }
            });
            b.dumpAsync(p[1].getFileDescriptor(), args);
            p[1].close();
            p[1] = null;
            String s = f.get(1500, TimeUnit.MILLISECONDS);
            return s;
        } catch (Throwable t) {
            error = "dump: " + t;
            return null;
        } finally {
            if (p != null) {
                try { if (p[1] != null) p[1].close(); } catch (Exception ignored) {}
                try { p[0].close(); } catch (Exception ignored) {}
            }
        }
    }

    private static long[] sumSection(String s, String header) {
        int i = s.indexOf(header);
        if (i < 0) return null;
        int start = i + header.length();
        // a secção acaba na próxima linha que termina em ':' com a mesma ou menor indentação
        int lineStart = s.lastIndexOf('\n', i) + 1;
        int indent = i - lineStart;
        int end = s.length();
        int pos = s.indexOf('\n', start);
        while (pos >= 0 && pos + 1 < s.length()) {
            int ls = pos + 1;
            int le = s.indexOf('\n', ls);
            if (le < 0) le = s.length();
            String line = s.substring(ls, le);
            int ind = 0;
            while (ind < line.length() && line.charAt(ind) == ' ') ind++;
            String tr = line.trim();
            if (ind <= indent && tr.endsWith(":") && !tr.isEmpty()) { end = ls; break; }
            pos = le < s.length() ? le : -1;
        }
        String sec = s.substring(start, end);
        long rx = 0, tx = 0;
        Matcher m = RX.matcher(sec);
        while (m.find()) rx += Long.parseLong(m.group(1));
        m = TX.matcher(sec);
        while (m.find()) tx += Long.parseLong(m.group(1));
        return new long[]{rx, tx};
    }

    /** Lê o dump do tethering e atualiza os contadores. */
    boolean read() { return read(true); }

    boolean read(boolean withClients) {
        long now = System.currentTimeMillis();
        if (now < nextTry) return ok;
        String s = dump(new String[]{"--short"});
        if (s == null || s.length() == 0 || s.contains("Permission Denial")) {
            ok = false;
            if (s != null && s.contains("Permission Denial")) error = "sem permissão DUMP";
            else if (s != null) error = "dump vazio";
            if (android.util.Log.isLoggable("SLINK", android.util.Log.DEBUG)) android.util.Log.d("SLINK", "bpf falhou: " + error);
            fails++;
            nextTry = now + Math.min(60000, 2000L * fails);
            return false;
        }
        fails = 0;
        long[] fwd = sumSection(s, "Forwarding stats:");
        long[] live = sumSection(s, "BPF stats:");
        ArrayList<String> tf = new ArrayList<>();
        Matcher tm = TETHERED.matcher(s);
        while (tm.find()) tf.add(tm.group(1));
        tethered = tf;
        if (fwd == null && live == null) { fwd = new long[]{0, 0}; live = fwd; }
        if (fwd == null) fwd = live;
        if (live == null) live = fwd;
        fwdRx = fwd[0]; fwdTx = fwd[1];
        liveRx = live[0]; liveTx = live[1];
        if (withClients) parseClients(s);
        ok = true;
        return true;
    }

    private static final Pattern FLOW = Pattern.compile("(?m)^\\s*(tcp|udp)\\s+\\S+\\s+\\S+\\s+(\\d+\\.\\d+\\.\\d+\\.\\d+):\\d+.*?(\\d+)ms\\s*$");

    private static final Pattern KNOWN = Pattern.compile("client: /(\\d+\\.\\d+\\.\\d+\\.\\d+) \\(([0-9a-f:]{17})\\)");
    /** Clientes ligados (IP -> MAC), segundo o serviço de tethering. */
    volatile Map<String, String> known = new LinkedHashMap<>();

    private void parseClients(String s) {
        LinkedHashMap<String, String> k = new LinkedHashMap<>();
        Matcher km = KNOWN.matcher(s);
        while (km.find()) k.put(km.group(1), km.group(2));
        known = k;
        LinkedHashMap<String, Integer> c = new LinkedHashMap<>();
        Matcher m = FLOW.matcher(s);
        while (m.find()) {
            long ago;
            try { ago = Long.parseLong(m.group(3)); } catch (Exception e) { continue; }
            if (ago > 60000) continue;
            String ip = m.group(2);
            if (!isPrivate(ip)) continue;
            Integer v = c.get(ip);
            c.put(ip, v == null ? 1 : v + 1);
        }
        clients = c;
        clientsAt = System.currentTimeMillis();
    }

    private static boolean isPrivate(String ip) {
        return ip.startsWith("10.") || ip.startsWith("192.168.") || ip.matches("^172\\.(1[6-9]|2\\d|3[01])\\..*");
    }

    /** Lista de clientes ligados, com os fluxos usados no último minuto. */
    List<String> clientList() {
        ArrayList<String> r = new ArrayList<>();
        Map<String, Integer> act = clients;
        Map<String, String> kn = known;
        for (Map.Entry<String, String> e : kn.entrySet()) {
            Integer f = act.get(e.getKey());
            r.add(e.getKey() + "  " + e.getValue() + (f != null ? "  · " + f + " fluxos ativos" : "  · inativo"));
        }
        for (Map.Entry<String, Integer> e : act.entrySet())
            if (!kn.containsKey(e.getKey())) r.add(e.getKey() + "  · " + e.getValue() + " fluxos ativos");
        return r;
    }
}
