package com.stonedge.link;

import android.net.TrafficStats;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Set;

/**
 * Lê os contadores do kernel/BPF e calcula as taxas.
 * Móvel: TrafficStats.getMobileRx/TxBytes (todas as interfaces móveis, inclui o tráfego dos clientes do hotspot).
 * Hotspot: soma das interfaces de partilha (wlan1, rndis0, ...) + tráfego descarregado para o hardware/BPF (TetherBpf).
 */
final class Sampler {
    interface MinuteSink {
        void onMinute(long minuteMs, long rx, long tx, long hOut, long hIn, double peakDown, double peakUp);
    }

    private static Sampler sI;

    static synchronized Sampler get() {
        if (sI == null) sI = new Sampler();
        return sI;
    }

    static final int HIST = 240;
    private final float[][] hist = new float[4][HIST];
    private int head, count;

    volatile double down, up, hsOut, hsIn;
    volatile double sessionPeakDown, sessionPeakUp;
    volatile boolean tetherActive;
    volatile String ifaceSummary = "";
    volatile long ticks;

    private long pT = -1, pMRx, pMTx, pFRx, pFTx, pLRx, pLTx, pHo, pHi, defRx, defTx;
    private boolean pHave;
    private int pIfCount;
    private final ArrayList<String> tIfs = new ArrayList<>();
    private final HashMap<String, long[]> pIf = new HashMap<>();
    private final HashMap<String, double[]> ifRate = new HashMap<>();
    private long lastScan;
    final TetherBpf bpf = new TetherBpf();

    private long minKey = -1, aRx, aTx, aHo, aHi;
    private double aPd, aPu;

    private Sampler() {}

    private static boolean tetherName(String n) {
        return n.startsWith("wlan") || n.startsWith("swlan") || n.startsWith("ap") || n.startsWith("softap")
                || n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm") || n.startsWith("bt-pan")
                || n.startsWith("eth");
    }

    static String kind(String n) {
        if (n.startsWith("rndis") || n.startsWith("usb") || n.startsWith("ncm")) return "USB";
        if (n.startsWith("bt-pan")) return "Bluetooth";
        if (n.startsWith("eth")) return "Ethernet";
        return "Wi-Fi";
    }

    private static final String[] CANDIDATES = {"wlan1", "wlan2", "swlan0", "softap0", "ap0", "ap_br_wlan1",
            "rndis0", "usb0", "ncm0", "bt-pan"};

    /** Interfaces de partilha: pela lista do serviço de tethering; sem ela, pelos nomes habituais. */
    private void scan(Set<String> netIfs) {
        ArrayList<String> found = new ArrayList<>();
        if (bpf.ok) {
            for (String n : bpf.tethered) if (!netIfs.contains(n)) found.add(n);
        } else {
            for (String n : CANDIDATES) if (!netIfs.contains(n) && TrafficStats.getTxBytes(n) > 0) found.add(n);
        }
        Collections.sort(found);
        if (Log.isLoggable("SLINK", Log.DEBUG))
            Log.d("SLINK", "scan: bpf=" + bpf.ok + " tethered=" + bpf.tethered + " redes=" + netIfs + " partilha=" + found + " erro=" + bpf.error);
        tIfs.clear();
        tIfs.addAll(found);
        pIf.keySet().retainAll(found);
        ifRate.keySet().retainAll(found);
    }

    synchronized void tick(Set<String> netIfs, MinuteSink sink) {
        long now = System.currentTimeMillis();
        long t = SystemClock.elapsedRealtimeNanos();

        double dt = pT < 0 ? 0 : (t - pT) / 1e9;
        if (pT >= 0 && dt < 0.2) return; // chamada repetida (poke): ignora

        // 1) contador móvel do sistema; lido ANTES do dump, porque o sistema só o atualiza depois do mapa BPF
        long mRx = TrafficStats.getMobileRxBytes(), mTx = TrafficStats.getMobileTxBytes();
        if (mRx < 0) mRx = 0;
        if (mTx < 0) mTx = 0;
        // 2) contadores BPF do hotspot: o tráfego acelerado salta os contadores normais e o sistema
        //    só o soma ao contador móvel a cada 5 s ("Forwarding stats"); o mapa BPF tem o valor vivo
        boolean due = !tIfs.isEmpty() || now - lastScan > 5000 || lastScan == 0;
        boolean dumped = due && bpf.read(MeterService.uiVisible);
        if (now - lastScan > 5000 || lastScan == 0 || (dumped && bpf.tethered.size() != tIfs.size())) {
            scan(netIfs);
            lastScan = now;
        }
        boolean haveBpf = dumped && !tIfs.isEmpty();
        long fRx = haveBpf ? bpf.fwdRx : 0, fTx = haveBpf ? bpf.fwdTx : 0;
        long lRx = haveBpf ? bpf.liveRx : 0, lTx = haveBpf ? bpf.liveTx : 0;
        // 3) interfaces de partilha (parte não acelerada)
        long ho = 0, hi = 0;
        StringBuilder sum = new StringBuilder();
        boolean ifReset = false;
        for (String n : tIfs) {
            long o = TrafficStats.getTxBytes(n), i = TrafficStats.getRxBytes(n);
            if (o < 0) o = 0;
            if (i < 0) i = 0;
            long[] p = pIf.get(n);
            double ro = 0, ri = 0;
            if (p == null) ifReset = true;
            else if (dt > 0) {
                ro = Math.max(0, o - p[0]) / dt;
                ri = Math.max(0, i - p[1]) / dt;
            }
            pIf.put(n, new long[]{o, i});
            ifRate.put(n, new double[]{ro, ri});
            ho += o;
            hi += i;
            if (sum.length() > 0) sum.append("\n");
            sum.append(String.format(Fmt.PT, "%-7s %-9s ↓ %s  ↑ %s", n, kind(n), Fmt.rate(ro), Fmt.rate(ri)));
        }
        tetherActive = !tIfs.isEmpty();

        boolean reset = pT < 0 || haveBpf != pHave || ifReset || tIfs.size() != pIfCount;
        long dM = mRx - pMRx, dMt = mTx - pMTx, dF = fRx - pFRx, dFt = fTx - pFTx;
        long dL = lRx - pLRx, dLt = lTx - pLTx, dHo = ho - pHo, dHi = hi - pHi;
        if (dM < 0 || dMt < 0 || dF < 0 || dFt < 0 || dL < 0 || dLt < 0 || dHo < 0 || dHi < 0) reset = true;
        pT = t; pMRx = mRx; pMTx = mTx; pFRx = fRx; pFTx = fTx; pLRx = lRx; pLTx = lTx; pHo = ho; pHi = hi;
        pHave = haveBpf; pIfCount = tIfs.size();
        if (reset) {
            defRx = defTx = 0;
            if (haveBpf) sum.append(sum.length() > 0 ? "\n" : "").append("BPF     acelerado ↓ —  ↑ —");
            ifaceSummary = sum.toString();
            return;
        }

        // móvel = parte não acelerada (contador do sistema − BPF já somado pelo sistema) + parte BPF viva.
        // O sistema soma os 5 s de BPF ao contador um pouco depois do "Forwarding stats": esse atraso fica
        // num défice que só se desconta à parte não acelerada, para a parte viva nunca cair a zero.
        long nRx = dM - dF, nTx = dMt - dFt;
        if (nRx < 0) { defRx += -nRx; nRx = 0; } else if (defRx > 0) { long u = Math.min(defRx, nRx); nRx -= u; defRx -= u; }
        if (nTx < 0) { defTx += -nTx; nTx = 0; } else if (defTx > 0) { long u = Math.min(defTx, nTx); nTx -= u; defTx -= u; }
        long dRx = nRx + dL, dTx = nTx + dLt;
        if (defRx > 64_000_000L) defRx = 0;
        if (defTx > 64_000_000L) defTx = 0;
        long dHoT = dHo + dL, dHiT = dHi + dLt;
        if (haveBpf) {
            if (sum.length() > 0) sum.append("\n");
            sum.append(String.format(Fmt.PT, "%-7s %-9s ↓ %s  ↑ %s", "BPF", "acelerado", Fmt.rate(dL / dt), Fmt.rate(dLt / dt)));
        }
        ifaceSummary = sum.toString();
        if (Log.isLoggable("SLINK", Log.DEBUG)) {
            Log.d("SLINK", "dt=" + Math.round(dt * 1000) + " mRx=" + mRx + " fRx=" + fRx + " lRx=" + lRx + " ho=" + ho
                    + " dM=" + dM + " dF=" + dF + " dL=" + dL + " dRx=" + dRx + " def=" + defRx + " dHo=" + dHoT);
        }

        down = dRx / dt;
        up = dTx / dt;
        hsOut = dHoT / dt;
        hsIn = dHiT / dt;
        long dHoAcc = dHoT, dHiAcc = dHiT;
        if (down > sessionPeakDown) sessionPeakDown = down;
        if (up > sessionPeakUp) sessionPeakUp = up;
        ticks++;

        hist[0][head] = (float) down;
        hist[1][head] = (float) up;
        hist[2][head] = (float) hsOut;
        hist[3][head] = (float) hsIn;
        head = (head + 1) % HIST;
        if (count < HIST) count++;

        long key = now / 60000L;
        if (minKey != key) {
            if (minKey > 0 && sink != null && (aRx | aTx | aHo | aHi) != 0) {
                try { sink.onMinute(minKey * 60000L, aRx, aTx, aHo, aHi, aPd, aPu); } catch (Exception ignored) {}
            }
            minKey = key;
            aRx = aTx = aHo = aHi = 0;
            aPd = aPu = 0;
        }
        aRx += dRx;
        aTx += dTx;
        aHo += dHoAcc;
        aHi += dHiAcc;
        if (down > aPd) aPd = down;
        if (up > aPu) aPu = up;
    }

    /** Copia o histórico (ordem cronológica) para out[4][HIST]; devolve o número de amostras. */
    synchronized int snapshot(float[][] out) {
        int start = (head - count + HIST) % HIST;
        for (int s = 0; s < 4; s++) {
            for (int k = 0; k < count; k++) out[s][k] = hist[s][(start + k) % HIST];
        }
        return count;
    }
}
