package com.stonedge.link;

import java.util.Locale;

/** Formatação em pt-PT (vírgula decimal, unidades SI de base 1000, como as Definições do Android). */
final class Fmt {
    static final Locale PT = new Locale("pt", "PT");
    static volatile boolean bits = true;

    private Fmt() {}

    static String n(double v, int dec) {
        return String.format(PT, "%." + dec + "f", v);
    }

    static String bytes(long b) {
        if (b < 0) return "—";
        if (b < 1000) return b + " B";
        double v = b;
        String[] u = {"B", "KB", "MB", "GB", "TB"};
        int i = 0;
        while (v >= 1000 && i < u.length - 1) { v /= 1000; i++; }
        return n(v, v < 10 ? 2 : v < 100 ? 1 : 0) + " " + u[i];
    }

    /** {número, unidade} para uma taxa em bytes/s. */
    static String[] rateParts(double bps) {
        if (bps < 0 || Double.isNaN(bps)) bps = 0;
        if (bits) {
            double b = bps * 8;
            if (b < 1e6) { double v = b / 1e3; return new String[]{n(v, v < 10 ? 1 : 0), "kbit/s"}; }
            if (b < 1e9) { double v = b / 1e6; return new String[]{n(v, v < 100 ? 1 : 0), "Mbit/s"}; }
            return new String[]{n(b / 1e9, 2), "Gbit/s"};
        } else {
            if (bps < 1e6) { double v = bps / 1e3; return new String[]{n(v, v < 10 ? 1 : 0), "KB/s"}; }
            if (bps < 1e9) { double v = bps / 1e6; return new String[]{n(v, v < 100 ? 1 : 0), "MB/s"}; }
            return new String[]{n(bps / 1e9, 2), "GB/s"};
        }
    }

    static String rate(double bps) {
        String[] p = rateParts(bps);
        return p[0] + " " + p[1];
    }

    /** Texto curto para o ícone da barra de estado: {"12,4", "Mb/s"}. */
    static String[] iconParts(double bps) {
        if (bps < 0 || Double.isNaN(bps)) bps = 0;
        double base = bits ? bps * 8 : bps;
        String[] units = bits ? new String[]{"kb/s", "Mb/s", "Gb/s"} : new String[]{"KB/s", "MB/s", "GB/s"};
        double v;
        int i;
        if (base < 1e6) { v = base / 1e3; i = 0; }
        else if (base < 1e9) { v = base / 1e6; i = 1; }
        else { v = base / 1e9; i = 2; }
        String s;
        if (v < 10) s = n(v, 1);
        else if (v < 100 && i > 0) s = n(v, 1);
        else s = n(v, 0);
        if (s.length() > 4 && s.contains(",")) s = n(v, 0);
        return new String[]{s, units[i]};
    }

    static String pct(double f) {
        if (Double.isNaN(f) || Double.isInfinite(f)) return "—";
        return n(f * 100, f < 0.1 ? 1 : 0) + "%";
    }

    static String kbps(int kbps) {
        if (kbps <= 0) return "—";
        return rate(kbps * 125.0);
    }
}
