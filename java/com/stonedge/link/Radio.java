package com.stonedge.link;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.telephony.CellSignalStrength;
import android.telephony.CellSignalStrengthGsm;
import android.telephony.CellSignalStrengthLte;
import android.telephony.CellSignalStrengthNr;
import android.telephony.CellSignalStrengthWcdma;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Estado da ligação móvel: tipo (5G/4G...), sinal, canais e estimativa de largura de banda do Android. */
final class Radio {
    private static Radio sI;

    static synchronized Radio get(Context c) {
        if (sI == null) sI = new Radio(c.getApplicationContext());
        return sI;
    }

    private final Context ctx;
    private final TelephonyManager tm;
    private final ConnectivityManager cm;
    private boolean started;
    private TelephonyCallback cb;

    volatile int dataType = TelephonyManager.NETWORK_TYPE_UNKNOWN;
    volatile int overrideType = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE;
    volatile boolean haveDisplayInfo;
    volatile int dataState = -1;
    volatile int[] cellBw = new int[0];
    volatile int level = -1;
    volatile String sig = "";
    volatile boolean roaming;
    volatile int dlKbps, ulKbps;
    volatile boolean cellUp, defaultIsCell, defaultIsWifi, defaultIsVpn;
    volatile String mobileIface = "";
    private final Map<Network, String> netIfaces = new ConcurrentHashMap<>();

    private Radio(Context c) {
        ctx = c;
        tm = c.getSystemService(TelephonyManager.class);
        cm = c.getSystemService(ConnectivityManager.class);
    }

    boolean phonePerm() {
        return ctx.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    synchronized void start() {
        if (started) return;
        started = true;
        registerTelephony();
        try {
            cm.registerNetworkCallback(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), cellCb);
        } catch (Exception ignored) {}
        try {
            cm.registerNetworkCallback(new NetworkRequest.Builder().clearCapabilities().build(), allCb);
        } catch (Exception ignored) {}
        try {
            cm.registerDefaultNetworkCallback(defCb);
        } catch (Exception ignored) {}
    }

    synchronized void restartTelephony() {
        if (!started) return;
        try { if (cb != null) tm.unregisterTelephonyCallback(cb); } catch (Exception ignored) {}
        cb = null;
        registerTelephony();
    }

    private void registerTelephony() {
        try {
            cb = new FullCb();
            tm.registerTelephonyCallback(ctx.getMainExecutor(), cb);
        } catch (SecurityException se) {
            try {
                cb = new BasicCb();
                tm.registerTelephonyCallback(ctx.getMainExecutor(), cb);
            } catch (Exception ignored) { cb = null; }
        } catch (Exception ignored) { cb = null; }
    }

    // ---- callbacks de telefonia ----
    private void onDisplay(TelephonyDisplayInfo d) {
        dataType = d.getNetworkType();
        overrideType = d.getOverrideNetworkType();
        haveDisplayInfo = true;
    }

    private void onService(ServiceState s) {
        try {
            int[] bw = s.getCellBandwidths();
            cellBw = bw == null ? new int[0] : bw;
        } catch (Exception ignored) {}
        roaming = s.getRoaming();
    }

    private void onSignal(SignalStrength ss) {
        level = ss.getLevel();
        StringBuilder b = new StringBuilder();
        for (CellSignalStrength c : ss.getCellSignalStrengths()) {
            if (b.length() > 0) b.append('\n');
            if (c instanceof CellSignalStrengthNr) {
                CellSignalStrengthNr n = (CellSignalStrengthNr) c;
                b.append("NR   RSRP ").append(v(n.getSsRsrp(), " dBm"))
                        .append(" · RSRQ ").append(v(n.getSsRsrq(), " dB"))
                        .append(" · SINR ").append(v(n.getSsSinr(), " dB"));
            } else if (c instanceof CellSignalStrengthLte) {
                CellSignalStrengthLte l = (CellSignalStrengthLte) c;
                b.append("LTE  RSRP ").append(v(l.getRsrp(), " dBm"))
                        .append(" · RSRQ ").append(v(l.getRsrq(), " dB"))
                        .append(" · SNR ").append(v(l.getRssnr(), " dB"));
            } else if (c instanceof CellSignalStrengthWcdma) {
                b.append("WCDMA ").append(v(c.getDbm(), " dBm"));
            } else if (c instanceof CellSignalStrengthGsm) {
                b.append("GSM  ").append(v(c.getDbm(), " dBm"));
            } else {
                b.append(v(c.getDbm(), " dBm"));
            }
        }
        sig = b.toString();
    }

    private static String v(int x, String u) {
        if (x == Integer.MAX_VALUE || x == Integer.MIN_VALUE) return "—";
        return x + u;
    }

    private class FullCb extends TelephonyCallback implements TelephonyCallback.DisplayInfoListener,
            TelephonyCallback.ServiceStateListener, TelephonyCallback.SignalStrengthsListener,
            TelephonyCallback.DataConnectionStateListener {
        @Override public void onDisplayInfoChanged(TelephonyDisplayInfo d) { onDisplay(d); }
        @Override public void onServiceStateChanged(ServiceState s) { onService(s); }
        @Override public void onSignalStrengthsChanged(SignalStrength s) { onSignal(s); }
        @Override public void onDataConnectionStateChanged(int state, int type) {
            dataState = state;
            if (!haveDisplayInfo && type != TelephonyManager.NETWORK_TYPE_UNKNOWN) dataType = type;
        }
    }

    private class BasicCb extends TelephonyCallback implements TelephonyCallback.ServiceStateListener,
            TelephonyCallback.SignalStrengthsListener {
        @Override public void onServiceStateChanged(ServiceState s) { onService(s); }
        @Override public void onSignalStrengthsChanged(SignalStrength s) { onSignal(s); }
    }

    // ---- callbacks de conectividade ----
    private final ConnectivityManager.NetworkCallback cellCb = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
            dlKbps = c.getLinkDownstreamBandwidthKbps();
            ulKbps = c.getLinkUpstreamBandwidthKbps();
            cellUp = true;
        }
        @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) {
            String i = lp.getInterfaceName();
            mobileIface = i == null ? "" : i;
        }
        @Override public void onLost(Network n) {
            cellUp = false;
            dlKbps = ulKbps = 0;
        }
    };

    private final ConnectivityManager.NetworkCallback allCb = new ConnectivityManager.NetworkCallback() {
        @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) {
            String i = lp.getInterfaceName();
            if (i != null) netIfaces.put(n, i);
        }
        @Override public void onLost(Network n) { netIfaces.remove(n); }
    };

    private final ConnectivityManager.NetworkCallback defCb = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
            defaultIsCell = c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
            defaultIsWifi = c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            defaultIsVpn = c.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        }
        @Override public void onLost(Network n) { defaultIsCell = defaultIsWifi = defaultIsVpn = false; }
    };

    Set<String> networkIfaceNames() {
        return new HashSet<>(netIfaces.values());
    }

    /** Atualiza o tipo de rede diretamente quando não há DisplayInfo. */
    void poll() {
        if (!haveDisplayInfo && phonePerm()) {
            try { dataType = tm.getDataNetworkType(); } catch (Exception ignored) {}
        }
    }

    String operator() {
        try {
            String n = tm.getNetworkOperatorName();
            return n == null ? "" : n;
        } catch (Exception e) { return ""; }
    }

    /** 0 = sem dados, 2..5 = geração. */
    int generation() {
        if (overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA
                || overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED
                || overrideType == 4 /* NR_NSA_MMWAVE */) return 5;
        switch (dataType) {
            case TelephonyManager.NETWORK_TYPE_NR: return 5;
            case TelephonyManager.NETWORK_TYPE_LTE:
            case 19 /* LTE_CA */:
            case TelephonyManager.NETWORK_TYPE_IWLAN: return 4;
            case TelephonyManager.NETWORK_TYPE_HSPAP:
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA:
            case TelephonyManager.NETWORK_TYPE_UMTS:
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA:
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B:
            case TelephonyManager.NETWORK_TYPE_EHRPD: return 3;
            case TelephonyManager.NETWORK_TYPE_EDGE:
            case TelephonyManager.NETWORK_TYPE_GPRS:
            case TelephonyManager.NETWORK_TYPE_GSM:
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT:
            case TelephonyManager.NETWORK_TYPE_IDEN: return 2;
            default: return 0;
        }
    }

    String typeLabel() {
        switch (overrideType) {
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA: return "5G NSA";
            case 4: return "5G mmWave";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED:
                return dataType == TelephonyManager.NETWORK_TYPE_NR ? "5G+ SA" : "5G+";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA: return "4G+";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO: return "4G+ Pro";
            default: break;
        }
        switch (dataType) {
            case TelephonyManager.NETWORK_TYPE_NR: return "5G SA";
            case TelephonyManager.NETWORK_TYPE_LTE: return "4G";
            case 19: return "4G+";
            case TelephonyManager.NETWORK_TYPE_IWLAN: return "IWLAN";
            case TelephonyManager.NETWORK_TYPE_HSPAP: return "3G H+";
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA: return "3G H";
            case TelephonyManager.NETWORK_TYPE_UMTS: return "3G";
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA: return "3G TD";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "2G E";
            case TelephonyManager.NETWORK_TYPE_GPRS: return "2G G";
            case TelephonyManager.NETWORK_TYPE_GSM: return "2G";
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B:
            case TelephonyManager.NETWORK_TYPE_EHRPD: return "3G EV-DO";
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT: return "2G CDMA";
            default: return cellUp ? "MÓVEL" : "SEM DADOS";
        }
    }

    String techDetail() {
        String base;
        switch (dataType) {
            case TelephonyManager.NETWORK_TYPE_NR: base = "NR (5G autónomo)"; break;
            case TelephonyManager.NETWORK_TYPE_LTE: base = "LTE"; break;
            case TelephonyManager.NETWORK_TYPE_HSPAP: base = "HSPA+"; break;
            case TelephonyManager.NETWORK_TYPE_UMTS: base = "UMTS"; break;
            case TelephonyManager.NETWORK_TYPE_EDGE: base = "EDGE"; break;
            case TelephonyManager.NETWORK_TYPE_UNKNOWN: base = "desconhecido"; break;
            default: base = "tipo " + dataType;
        }
        switch (overrideType) {
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA: return base + " + NR (5G não autónomo)";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED: return base + " + NR avançado";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_CA: return base + " com agregação de portadoras";
            case TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_LTE_ADVANCED_PRO: return base + " Advanced Pro";
            default: return base;
        }
    }

    String bandwidthText() {
        int[] bw = cellBw;
        if (bw == null || bw.length == 0) return "Canais: —";
        StringBuilder b = new StringBuilder("Canais: ");
        int tot = 0;
        for (int i = 0; i < bw.length; i++) {
            if (i > 0) b.append(" + ");
            b.append(Fmt.n(bw[i] / 1000.0, bw[i] % 1000 == 0 ? 0 : 1)).append(" MHz");
            tot += bw[i];
        }
        if (bw.length > 1) b.append("  (Σ ").append(Fmt.n(tot / 1000.0, 0)).append(" MHz)");
        return b.toString();
    }
}
