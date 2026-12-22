package com.stonedge.link;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int MOBILE = ConnectivityManager.TYPE_MOBILE, WIFI = ConnectivityManager.TYPE_WIFI;
    private static final long DAY = 86400000L;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService exec = Executors.newSingleThreadExecutor();
    private final SimpleDateFormat fClock = new SimpleDateFormat("HH:mm:ss", Fmt.PT),
            fDd = new SimpleDateFormat("dd", Fmt.PT), fDay = new SimpleDateFormat("EEEE, dd/MM/yyyy", Fmt.PT),
            fMon = new SimpleDateFormat("MMM", Fmt.PT), fDate = new SimpleDateFormat("dd/MM/yyyy", Fmt.PT),
            fShort = new SimpleDateFormat("dd/MM", Fmt.PT);

    private final View[] pages = new View[3];
    private final TextView[] tabs = new TextView[3];
    private final View[] tabLines = new View[3];
    private int tab;
    private boolean resumed;
    private long lastToday, last24h, lastSvcCheck;

    // ao vivo
    private LinearLayout permPanel;
    private TextView permText, tvClock, tvLive, tvType, tvTech, tvOper, tvSig, tvChan, tvState;
    private Views.Signal sigBars;
    private Views.Gauge gauge;
    private TextView tileUp, tileHsOut, tileHsIn;
    private Views.Meter capDown, capUp;
    private TextView tvCapDown, tvCapUp;
    private Views.Graph liveGraph, dayGraph;
    private TextView tdMobRx, tdMobTx, tdHsRx, tdHsTx, tdNote, tvBattery;
    private final ArrayList<TextView> refreshChips = new ArrayList<>();
    private TextView chipBits, chipBytes;
    private volatile double peak24Down, peak30Down, peak24Up, peak30Up;
    private final float[][] snap = new float[4][Sampler.HIST];

    // consumos
    private int netType = MOBILE;
    private boolean monthly;
    private TextView chMob, chWifi, chDaily, chMonthly, usageSel, usageFoot, tvCycle;
    private Views.Bars usageBars;
    private LinearLayout appList;
    private long[] uStarts = new long[0], uRx = new long[0], uTx = new long[0];
    private long uNow;
    private volatile long earliestMob, earliestWifi;
    private int usageGen;

    // hotspot
    private TextView hsOutBig, hsInBig, hsIfaces, hsClients, hsToday, hsCycle, hsSel;
    private Views.Graph hsGraph;
    private Views.Bars hsBars;
    private long[] hStarts = new long[0], hRx = new long[0], hTx = new long[0];

    private final Runnable uiLoop = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            long now = System.currentTimeMillis();
            if (!MeterService.running && now - lastSvcCheck > 5000) {
                lastSvcCheck = now;
                MeterService.start(MainActivity.this);
            }
            updateLive();
            if (now - lastToday > 30000) loadToday();
            if (now - last24h > 60000) load24h();
            h.postDelayed(this, Math.max(250, Prefs.refresh(MainActivity.this) / 2));
        }
    };

    // ================================================================== ciclo de vida
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Hud.init(this);
        Fmt.bits = Prefs.bits(this);
        setContentView(buildRoot());
        Radio.get(this).start();
        MeterService.start(this);
        askPermissions();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        MeterService.uiVisible = true;
        MeterService.poke();
        refreshPerms();
        lastToday = last24h = 0;
        h.removeCallbacks(uiLoop);
        h.post(uiLoop);
        if (tab == 1) loadUsage();
        if (tab == 2) loadHotspot();
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        MeterService.uiVisible = false;
        h.removeCallbacks(uiLoop);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        exec.shutdownNow();
    }

    private void askPermissions() {
        ArrayList<String> p = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
            p.add(Manifest.permission.READ_PHONE_STATE);
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            p.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!p.isEmpty()) requestPermissions(p.toArray(new String[0]), 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        Radio.get(this).restartTelephony();
        refreshPerms();
    }

    private void refreshPerms() {
        StringBuilder m = new StringBuilder();
        if (!UsageRepo.hasAccess(this)) m.append("• Acesso a dados de utilização — consumos por app, histórico e hotspot\n");
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
            m.append("• Telefone — tipo de rede (5G/4G) e canais\n");
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            m.append("• Notificações — velocidade na barra de estado\n");
        permPanel.setVisibility(m.length() == 0 ? View.GONE : View.VISIBLE);
        permText.setText(m.toString().trim());
        try {
            boolean ign = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
            tvBattery.setText(ign ? "Bateria: sem restrições (o registo continua com o ecrã desligado)"
                    : "Bateria: otimizada — toca para deixar a app correr sem restrições");
            tvBattery.setTextColor(ign ? Hud.LIME : Hud.AMBER);
        } catch (Exception ignored) {}
    }

    // ================================================================== construção da UI
    private int dp(float v) { return Hud.dp(v); }

    private TextView text(CharSequence s, float sp, int color, Typeface tf) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(tf);
        return t;
    }

    private TextView label(String s, int color) {
        TextView t = text(s.toUpperCase(Fmt.PT), 11, color, Hud.COND_B);
        t.setLetterSpacing(0.16f);
        return t;
    }

    private LinearLayout vbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout hbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private static LinearLayout.LayoutParams mw() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    private void space(LinearLayout p, float d) {
        p.addView(new View(this), new LinearLayout.LayoutParams(1, dp(d)));
    }

    private LinearLayout panel(LinearLayout parent, String title, int accent) {
        LinearLayout p = vbox();
        p.setBackground(new Hud.Panel(accent));
        p.setPadding(dp(16), dp(14), dp(16), dp(16));
        if (title != null) {
            p.addView(label(title, accent));
            space(p, 10);
        }
        LinearLayout.LayoutParams lp = mw();
        lp.setMargins(0, dp(6), 0, dp(6));
        parent.addView(p, lp);
        return p;
    }

    private TextView chip(String s, View.OnClickListener l) {
        TextView t = text(s, 13, Hud.TXT, Hud.COND_B);
        t.setPadding(dp(14), dp(7), dp(14), dp(7));
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(l);
        setChip(t, false);
        return t;
    }

    private void setChip(TextView t, boolean sel) {
        t.setBackground(Hud.chipBg(sel, Hud.CYAN));
        t.setTextColor(sel ? Hud.CYAN : Hud.TXT);
    }

    private void addChip(LinearLayout row, TextView chip) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(8), 0);
        row.addView(chip, lp);
    }

    /** Bloco "rótulo / valor" usado nas grelhas de totais. */
    private TextView stat(LinearLayout row, String lab, int color) {
        LinearLayout b = vbox();
        b.addView(label(lab, Hud.DIM));
        space(b, 3);
        TextView v = text("—", 19, color, Hud.MONO_B);
        b.addView(v);
        row.addView(b, weight(1));
        return v;
    }

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(new Hud.Bg());
        LinearLayout main = vbox();
        root.addView(main, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // cabeçalho
        LinearLayout head = hbox();
        head.setPadding(dp(18), dp(14), dp(18), dp(4));
        LinearLayout tl = vbox();
        SpannableString title = new SpannableString("STONEDGE LINK");
        title.setSpan(new ForegroundColorSpan(Hud.CYAN), 9, 13, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView tt = text(title, 25, Hud.TXT, Hud.COND_B);
        tt.setLetterSpacing(0.1f);
        tt.setShadowLayer(dp(10), 0, 0, Hud.a(Hud.CYAN, 140));
        tl.addView(tt);
        TextView st = label("monitor de dados móveis · hotspot", Hud.FAINT);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tl.addView(st);
        head.addView(tl, weight(1));
        LinearLayout tr = vbox();
        tr.setGravity(Gravity.END);
        tvLive = label("● ao vivo", Hud.LIME);
        tr.addView(tvLive);
        tvClock = text("--:--:--", 12, Hud.DIM, Hud.MONO_B);
        tvClock.setGravity(Gravity.END);
        tr.addView(tvClock);
        head.addView(tr);
        main.addView(head, mw());

        // separadores
        LinearLayout tabRow = hbox();
        tabRow.setPadding(dp(12), dp(6), dp(12), 0);
        String[] names = {"AO VIVO", "CONSUMOS", "HOTSPOT"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout tb = vbox();
            tb.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView t = text(names[i], 13, Hud.DIM, Hud.COND_B);
            t.setLetterSpacing(0.16f);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(8), 0, dp(8));
            tb.addView(t, mw());
            View line = new View(this);
            tb.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
            tb.setOnClickListener(v -> showTab(idx));
            tabs[i] = t;
            tabLines[i] = line;
            tabRow.addView(tb, weight(1));
        }
        main.addView(tabRow, mw());

        FrameLayout pf = new FrameLayout(this);
        main.addView(pf, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        pages[0] = scroll(pf, buildLive());
        pages[1] = scroll(pf, buildUsage());
        pages[2] = scroll(pf, buildHotspot());
        showTab(0);
        return root;
    }

    private View scroll(FrameLayout parent, LinearLayout content) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        content.setPadding(dp(14), dp(6), dp(14), dp(28));
        sv.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return sv;
    }

    private void showTab(int i) {
        tab = i;
        for (int k = 0; k < 3; k++) {
            pages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
            tabs[k].setTextColor(k == i ? Hud.CYAN : Hud.DIM);
            tabLines[k].setBackgroundColor(k == i ? Hud.CYAN : Hud.a(Hud.BLUE, 60));
        }
        if (i == 1) loadUsage();
        if (i == 2) loadHotspot();
    }

    // ------------------------------------------------------------------ página AO VIVO
    private LinearLayout buildLive() {
        LinearLayout c = vbox();

        permPanel = panel(c, "permissões em falta", Hud.AMBER);
        permText = text("", 13, Hud.TXT, Hud.COND);
        permPanel.addView(permText);
        space(permPanel, 10);
        LinearLayout pr = hbox();
        addChip(pr, chip("DADOS DE UTILIZAÇÃO", v -> {
            try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); } catch (Exception ignored) {}
        }));
        addChip(pr, chip("PEDIR PERMISSÕES", v -> askPermissions()));
        permPanel.addView(pr);

        // ligação
        LinearLayout lk = panel(c, "ligação móvel", Hud.CYAN);
        LinearLayout r1 = hbox();
        LinearLayout r1l = vbox();
        tvType = text("—", 40, Hud.CYAN, Hud.COND_B);
        tvType.setShadowLayer(dp(14), 0, 0, Hud.a(Hud.CYAN, 170));
        r1l.addView(tvType);
        tvTech = text("", 12, Hud.DIM, Hud.COND);
        r1l.addView(tvTech);
        r1.addView(r1l, weight(1));
        LinearLayout r1r = vbox();
        r1r.setGravity(Gravity.END);
        sigBars = new Views.Signal(this);
        r1r.addView(sigBars, new LinearLayout.LayoutParams(dp(38), dp(26)));
        space(r1r, 4);
        tvOper = text("", 13, Hud.TXT, Hud.COND_B);
        tvOper.setGravity(Gravity.END);
        r1r.addView(tvOper);
        r1.addView(r1r);
        lk.addView(r1, mw());
        space(lk, 10);
        tvSig = text("", 12, Hud.TXT, Hud.MONO_B);
        tvSig.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lk.addView(tvSig);
        space(lk, 6);
        tvChan = text("", 12, Hud.DIM, Hud.COND);
        lk.addView(tvChan);
        tvState = text("", 12, Hud.DIM, Hud.COND);
        lk.addView(tvState);

        // mostrador
        LinearLayout gp = panel(c, null, Hud.CYAN);
        gauge = new Views.Gauge(this);
        gp.addView(gauge, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(268)));
        LinearLayout tiles = hbox();
        tileUp = stat(tiles, "upload móvel", Hud.MAG);
        tileHsOut = stat(tiles, "hotspot ↓", Hud.LIME);
        tileHsIn = stat(tiles, "hotspot ↑", Hud.AMBER);
        gp.addView(tiles, mw());

        // capacidade vs uso
        LinearLayout cp = panel(c, "capacidade vs utilização", Hud.BLUE);
        cp.addView(label("download", Hud.DIM));
        space(cp, 6);
        capDown = new Views.Meter(this);
        cp.addView(capDown, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(9)));
        space(cp, 6);
        tvCapDown = text("", 13, Hud.TXT, Hud.COND);
        cp.addView(tvCapDown);
        space(cp, 12);
        cp.addView(label("upload", Hud.DIM));
        space(cp, 6);
        capUp = new Views.Meter(this);
        cp.addView(capUp, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(9)));
        space(cp, 6);
        tvCapUp = text("", 13, Hud.TXT, Hud.COND);
        cp.addView(tvCapUp);
        space(cp, 10);
        TextView note = text("Estimativa = valor que o Android calcula para esta ligação (sinal + débito recente); costuma ser "
                + "conservador. Pico = máximo medido por esta app. Barra = uso atual; linha branca = estimativa; "
                + "a escala vai até ao maior dos dois.", 11, Hud.FAINT, Hud.COND);
        cp.addView(note);

        // gráfico ao vivo
        LinearLayout gl = panel(c, "tráfego ao vivo", Hud.CYAN);
        liveGraph = new Views.Graph(this);
        liveGraph.style(new int[]{Hud.CYAN, Hud.MAG, Hud.LIME}, new boolean[]{true, false, false}, null);
        gl.addView(liveGraph, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170)));
        space(gl, 8);
        gl.addView(legend(new String[]{"download móvel", "upload móvel", "hotspot ↓"}, new int[]{Hud.CYAN, Hud.MAG, Hud.LIME}));

        // hoje
        LinearLayout td = panel(c, "hoje", Hud.LIME);
        LinearLayout t1 = hbox();
        tdMobRx = stat(t1, "móvel ↓", Hud.CYAN);
        tdMobTx = stat(t1, "móvel ↑", Hud.MAG);
        td.addView(t1, mw());
        space(td, 12);
        LinearLayout t2 = hbox();
        tdHsRx = stat(t2, "hotspot ↓", Hud.LIME);
        tdHsTx = stat(t2, "hotspot ↑", Hud.AMBER);
        td.addView(t2, mw());
        space(td, 10);
        tdNote = text("", 11, Hud.FAINT, Hud.COND);
        td.addView(tdNote);

        // registo 24 h
        LinearLayout dg = panel(c, "registo · últimas 24 h", Hud.MAG);
        dayGraph = new Views.Graph(this);
        dayGraph.style(new int[]{Hud.CYAN, Hud.MAG, Hud.LIME}, new boolean[]{true, false, false}, new String[]{"−24 h", "−12 h", "agora"});
        dg.addView(dayGraph, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));
        space(dg, 8);
        dg.addView(legend(new String[]{"download (média/min)", "upload", "hotspot ↓"}, new int[]{Hud.CYAN, Hud.MAG, Hud.LIME}));

        // definições
        LinearLayout sp = panel(c, "atualização e unidades", Hud.BLUE);
        LinearLayout rr = hbox();
        int[] ms = {500, 1000, 2000, 5000};
        String[] ml = {"0,5 s", "1 s", "2 s", "5 s"};
        for (int i = 0; i < ms.length; i++) {
            final int v = ms[i];
            TextView ch = chip(ml[i], x -> {
                Prefs.setRefresh(this, v);
                syncSettingChips();
                MeterService.poke();
            });
            ch.setTag(v);
            refreshChips.add(ch);
            addChip(rr, ch);
        }
        sp.addView(rr);
        space(sp, 10);
        LinearLayout ur = hbox();
        chipBits = chip("Mbit/s", x -> setUnits(true));
        chipBytes = chip("MB/s", x -> setUnits(false));
        addChip(ur, chipBits);
        addChip(ur, chipBytes);
        sp.addView(ur);
        space(sp, 12);
        tvBattery = text("", 12, Hud.DIM, Hud.COND);
        tvBattery.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {}
        });
        sp.addView(tvBattery);
        syncSettingChips();
        return c;
    }

    private View legend(String[] names, int[] colors) {
        LinearLayout r = hbox();
        for (int i = 0; i < names.length; i++) {
            View d = new View(this);
            d.setBackgroundColor(colors[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(12), dp(3));
            lp.setMargins(0, 0, dp(5), 0);
            r.addView(d, lp);
            TextView t = text(names[i], 11, Hud.DIM, Hud.COND);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.setMargins(0, 0, dp(12), 0);
            r.addView(t, tp);
        }
        return r;
    }

    private void syncSettingChips() {
        int cur = Prefs.refresh(this);
        for (TextView t : refreshChips) setChip(t, ((Integer) t.getTag()) == cur);
        setChip(chipBits, Fmt.bits);
        setChip(chipBytes, !Fmt.bits);
    }

    private void setUnits(boolean bits) {
        Fmt.bits = bits;
        Prefs.setBits(this, bits);
        syncSettingChips();
        MeterService.poke();
        updateLive();
        lastToday = 0;
    }

    private void updateLive() {
        Sampler s = Sampler.get();
        Radio r = Radio.get(this);
        tvClock.setText(fClock.format(new Date()));
        tvLive.setTextColor(MeterService.running ? Hud.LIME : Hud.RED);
        tvLive.setText(MeterService.running ? "● AO VIVO" : "● PARADO");

        int gen = r.generation();
        tvType.setText(r.typeLabel());
        tvType.setTextColor(Hud.genColor(gen));
        tvType.setShadowLayer(dp(14), 0, 0, Hud.a(Hud.genColor(gen), 170));
        tvTech.setText(r.techDetail());
        tvOper.setText(r.operator() + (r.roaming ? "  ·  ROAMING" : ""));
        sigBars.set(r.level);
        tvSig.setText(r.sig.isEmpty() ? "Sinal: —" : r.sig);
        tvChan.setText(r.bandwidthText());
        String state;
        if (!r.cellUp) state = "Sem ligação de dados móveis";
        else {
            state = "Dados móveis ligados";
            if (!r.mobileIface.isEmpty()) state += " · " + r.mobileIface;
            if (r.defaultIsVpn) state += " · via VPN";
            else if (r.defaultIsWifi) state += " · o Wi-Fi é a rota principal";
        }
        tvState.setText(state);
        tvState.setTextColor(r.cellUp ? Hud.DIM : Hud.RED);

        double est = r.dlKbps > 0 ? r.dlKbps * 125.0 : 0, estUp = r.ulKbps > 0 ? r.ulKbps * 125.0 : 0;
        double pk30 = Math.max(peak30Down, s.sessionPeakDown), pk24 = Math.max(peak24Down, s.sessionPeakDown);
        double pkUp30 = Math.max(peak30Up, s.sessionPeakUp), pkUp24 = Math.max(peak24Up, s.sessionPeakUp);
        // referência = o maior entre a estimativa do Android e o pico medido em 30 dias
        boolean refIsPeak = pk30 > est;
        double ref = Math.max(est, pk30);
        double gmax = Math.max(ref, s.down);
        String sub = ref <= 0 ? "sem referência de capacidade"
                : Fmt.pct(s.down / ref) + (refIsPeak ? " do pico medido (30 dias)" : " da estimativa do Android");
        gauge.set(s.down, gmax, sub, est > 0 && s.down > est ? Hud.AMBER : Hud.DIM, gmax > 0 ? Fmt.rate(gmax) : "");
        tileUp.setText(Fmt.rate(s.up));
        tileHsOut.setText(s.tetherActive ? Fmt.rate(s.hsOut) : "desligado");
        tileHsIn.setText(s.tetherActive ? Fmt.rate(s.hsIn) : "—");
        tileHsOut.setTextSize(TypedValue.COMPLEX_UNIT_SP, s.tetherActive ? 15 : 13);
        tileHsIn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tileUp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);

        double scaleD = Math.max(Math.max(Math.max(est, pk30), s.down), 1);
        capDown.set((float) (s.down / scaleD), est > 0 ? (float) (est / scaleD) : -1, Hud.CYAN);
        tvCapDown.setText("Em uso " + Fmt.rate(s.down) + "  ·  estimativa " + (est > 0 ? Fmt.rate(est) + "  (" + Fmt.pct(s.down / est) + ")" : "—")
                + "\nPicos medidos: 24 h " + Fmt.rate(pk24) + "  ·  30 dias " + Fmt.rate(pk30));
        double scaleU = Math.max(Math.max(Math.max(estUp, pkUp30), s.up), 1);
        capUp.set((float) (s.up / scaleU), estUp > 0 ? (float) (estUp / scaleU) : -1, Hud.MAG);
        tvCapUp.setText("Em uso " + Fmt.rate(s.up) + "  ·  estimativa " + (estUp > 0 ? Fmt.rate(estUp) + "  (" + Fmt.pct(s.up / estUp) + ")" : "—")
                + "\nPicos medidos: 24 h " + Fmt.rate(pkUp24) + "  ·  30 dias " + Fmt.rate(pkUp30));

        int n = s.snapshot(snap);
        if (tab == 0) liveGraph.set(new float[][]{snap[0], snap[1], snap[2]}, n, Sampler.HIST);
        if (tab == 2) {
            hsOutBig.setText(s.tetherActive ? Fmt.rate(s.hsOut) : "—");
            hsInBig.setText(s.tetherActive ? Fmt.rate(s.hsIn) : "—");
            hsGraph.set(new float[][]{snap[2], snap[3]}, n, Sampler.HIST);
            String ifs = s.ifaceSummary;
            hsIfaces.setText(s.tetherActive ? ifs : "Hotspot e ancoragem USB desligados");
            TetherBpf b = s.bpf;
            List<String> cl = b.clientList();
            if (b.ok) {
                hsClients.setText(cl.isEmpty() ? "Clientes ligados: nenhum"
                        : "Clientes ligados (" + cl.size() + ")  ·  IP · MAC · fluxos no último minuto\n" + join(cl));
            } else {
                hsClients.setText("Contadores BPF indisponíveis" + (b.error.isEmpty() ? "" : " (" + b.error + ")")
                        + ": o tráfego acelerado por hardware pode não aparecer na taxa.");
            }
        }
    }

    private static String join(List<String> l) {
        StringBuilder b = new StringBuilder();
        for (String s : l) { if (b.length() > 0) b.append('\n'); b.append("  ").append(s); }
        return b.toString();
    }

    private void loadToday() {
        lastToday = System.currentTimeMillis();
        exec.execute(() -> {
            long now = System.currentTimeMillis(), d0 = Period.dayStart(now);
            long[] mob = UsageRepo.device(this, MOBILE, d0, now);
            long[] hs = UsageRepo.uid(this, MOBILE, UsageRepo.UID_TETHERING, d0, now);
            LogDb db = LogDb.get(this);
            double[] p24 = db.peaks(now - DAY), p30 = db.peaks(now - 30 * DAY);
            long first = db.first();
            h.post(() -> {
                peak24Down = p24[0]; peak24Up = p24[1];
                peak30Down = p30[0]; peak30Up = p30[1];
                tdMobRx.setText(mob == null ? "—" : Fmt.bytes(mob[0]));
                tdMobTx.setText(mob == null ? "—" : Fmt.bytes(mob[1]));
                tdHsRx.setText(hs == null ? "—" : Fmt.bytes(hs[0]));
                tdHsTx.setText(hs == null ? "—" : Fmt.bytes(hs[1]));
                String n = mob == null ? "Sem acesso a dados de utilização." :
                        "Desde as 00:00 · móvel total " + Fmt.bytes(mob[0] + mob[1]) + " · fonte: registo do Android";
                if (first > 0) n += "\nRegisto da app desde " + fDate.format(new Date(first)) + " " + fClock.format(new Date(first)).substring(0, 5);
                tdNote.setText(n);
            });
        });
    }

    private void load24h() {
        last24h = System.currentTimeMillis();
        exec.execute(() -> {
            float[][] d = LogDb.get(this).last24h(System.currentTimeMillis());
            h.post(() -> dayGraph.set(d, 1440, 1440));
        });
    }

    // ------------------------------------------------------------------ página CONSUMOS
    private LinearLayout buildUsage() {
        LinearLayout c = vbox();
        space(c, 4);
        LinearLayout r1 = hbox();
        chMob = chip("DADOS MÓVEIS", v -> { netType = MOBILE; loadUsage(); });
        chWifi = chip("WI-FI", v -> { netType = WIFI; loadUsage(); });
        addChip(r1, chMob);
        addChip(r1, chWifi);
        c.addView(r1);
        space(c, 8);
        LinearLayout r2 = hbox();
        chDaily = chip("DIÁRIO", v -> { monthly = false; loadUsage(); });
        chMonthly = chip("MENSAL", v -> { monthly = true; loadUsage(); });
        addChip(r2, chDaily);
        addChip(r2, chMonthly);
        c.addView(r2);
        space(c, 4);

        LinearLayout hp = panel(c, "histórico", Hud.CYAN);
        usageBars = new Views.Bars(this);
        usageBars.listener(this::selectUsage);
        hp.addView(usageBars, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180)));
        space(hp, 10);
        usageSel = text("", 14, Hud.TXT, Hud.COND_B);
        hp.addView(usageSel);
        space(hp, 4);
        hp.addView(legend(new String[]{"download", "upload", "toca numa barra para ver as apps"}, new int[]{Hud.CYAN, Hud.MAG, 0}));

        LinearLayout ap = panel(c, "apps", Hud.MAG);
        appList = vbox();
        ap.addView(appList, mw());

        LinearLayout fp = panel(c, "fonte e ciclo", Hud.BLUE);
        usageFoot = text("", 12, Hud.DIM, Hud.COND);
        fp.addView(usageFoot);
        space(fp, 10);
        LinearLayout cy = hbox();
        TextView cl = text("O ciclo mensal começa no dia", 13, Hud.TXT, Hud.COND);
        cy.addView(cl, weight(1));
        addChip(cy, chip("−", v -> { Prefs.setCycleDay(this, Prefs.cycleDay(this) - 1); syncCycle(); if (monthly) loadUsage(); }));
        tvCycle = text("1", 18, Hud.CYAN, Hud.MONO_B);
        tvCycle.setPadding(dp(6), 0, dp(14), 0);
        cy.addView(tvCycle);
        addChip(cy, chip("+", v -> { Prefs.setCycleDay(this, Prefs.cycleDay(this) + 1); syncCycle(); if (monthly) loadUsage(); }));
        fp.addView(cy, mw());
        syncCycle();
        return c;
    }

    private void syncCycle() {
        tvCycle.setText(String.valueOf(Prefs.cycleDay(this)));
    }

    private void loadUsage() {
        setChip(chMob, netType == MOBILE);
        setChip(chWifi, netType == WIFI);
        setChip(chDaily, !monthly);
        setChip(chMonthly, monthly);
        final int nt = netType;
        final boolean mon = monthly;
        final int cd = Prefs.cycleDay(this);
        final int gen = ++usageGen;
        usageSel.setText("A ler o registo do Android…");
        if (!UsageRepo.hasAccess(this)) {
            usageSel.setText("Sem acesso a dados de utilização: dá a permissão na página AO VIVO.");
            return;
        }
        exec.execute(() -> {
            long now = System.currentTimeMillis();
            long[] st = mon ? Period.cycles(6, now, cd) : Period.days(31, now);
            int n = st.length;
            long[] rx = new long[n], tx = new long[n];
            String[] lab = new String[n];
            for (int i = 0; i < n; i++) {
                long e = i + 1 < n ? st[i + 1] : now;
                long[] v = UsageRepo.device(this, nt, st[i], e);
                if (v != null) { rx[i] = v[0]; tx[i] = v[1]; }
                lab[i] = mon ? fMon.format(new Date(st[i])).replace(".", "") : fDd.format(new Date(st[i]));
            }
            long early = nt == MOBILE ? earliestMob : earliestWifi;
            if (early == 0) {
                early = UsageRepo.earliest(this, nt, now);
                if (nt == MOBILE) earliestMob = early; else earliestWifi = early;
            }
            final long fe = early;
            h.post(() -> {
                if (gen != usageGen) return;
                uStarts = st; uRx = rx; uTx = tx; uNow = now;
                usageBars.set(rx, tx, lab, mon ? 1 : 5);
                usageBars.select(n - 1);
                usageFoot.setText("Fonte: registo interno do Android (NetworkStats), que inclui o consumo anterior à instalação da app. "
                        + (fe > 0 ? "Há dados " + (nt == MOBILE ? "móveis" : "Wi-Fi") + " desde " + fDate.format(new Date(fe)) + "." : "Sem dados nesta rede.")
                        + " O Android guarda cerca de 90 dias por app; daí para trás os dias aparecem vazios.");
                selectUsage(n - 1);
            });
        });
    }

    private String periodName(int i, long[] starts, long now, boolean mon) {
        long s = starts[i];
        if (!mon) {
            String d = fDay.format(new Date(s));
            d = Character.toUpperCase(d.charAt(0)) + d.substring(1);
            return i == starts.length - 1 ? "Hoje · " + d : d;
        }
        long e = i + 1 < starts.length ? starts[i + 1] - DAY : now;
        return "Ciclo " + fShort.format(new Date(s)) + " – " + (i + 1 < starts.length ? fShort.format(new Date(e)) : "hoje");
    }

    private void selectUsage(int i) {
        if (i < 0 || i >= uStarts.length) return;
        final long s = uStarts[i], e = i + 1 < uStarts.length ? uStarts[i + 1] : uNow;
        final int nt = netType;
        final int gen = usageGen;
        usageSel.setText(periodName(i, uStarts, uNow, monthly) + "\n↓ " + Fmt.bytes(uRx[i]) + "   ↑ " + Fmt.bytes(uTx[i]) + "   Σ " + Fmt.bytes(uRx[i] + uTx[i]));
        appList.removeAllViews();
        appList.addView(text("A carregar…", 13, Hud.DIM, Hud.COND));
        exec.execute(() -> {
            List<UsageRepo.App> apps = UsageRepo.perApp(this, nt, s, e);
            h.post(() -> {
                if (gen != usageGen || usageBars.selected() != i) return;
                fillApps(apps);
            });
        });
    }

    private void fillApps(List<UsageRepo.App> apps) {
        appList.removeAllViews();
        if (apps == null) {
            appList.addView(text("Sem acesso ao registo do Android.", 13, Hud.AMBER, Hud.COND));
            return;
        }
        if (apps.isEmpty()) {
            appList.addView(text("Sem tráfego neste período.", 13, Hud.DIM, Hud.COND));
            return;
        }
        long top = apps.get(0).total();
        int shown = 0;
        for (UsageRepo.App a : apps) {
            if (shown++ >= 80) break;
            LinearLayout row = hbox();
            row.setPadding(0, dp(6), 0, dp(6));
            ImageView iv = new ImageView(this);
            Drawable d = a.icon;
            if (d == null) {
                String sig = a.uid == UsageRepo.UID_TETHERING ? "HS" : a.uid == UsageRepo.UID_REMOVED ? "×" : a.uid < 10000 ? "SYS" : "?";
                d = new Hud.Badge(sig, a.uid == UsageRepo.UID_TETHERING ? Hud.LIME : Hud.BLUE);
            }
            iv.setImageDrawable(d);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(34), dp(34));
            ip.setMargins(0, 0, dp(12), 0);
            row.addView(iv, ip);
            LinearLayout mid = vbox();
            LinearLayout nameRow = hbox();
            TextView nm = text(a.name, 14, Hud.TXT, Hud.COND_B);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nameRow.addView(nm, weight(1));
            TextView tot = text(Fmt.bytes(a.total()), 14, a.uid == UsageRepo.UID_TETHERING ? Hud.LIME : Hud.CYAN, Hud.MONO_B);
            nameRow.addView(tot);
            mid.addView(nameRow, mw());
            space(mid, 4);
            Views.Meter m = new Views.Meter(this);
            m.set(top > 0 ? (float) a.total() / top : 0, -1, a.uid == UsageRepo.UID_TETHERING ? Hud.LIME : Hud.CYAN);
            mid.addView(m, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)));
            space(mid, 3);
            mid.addView(text("↓ " + Fmt.bytes(a.rx) + "   ↑ " + Fmt.bytes(a.tx) + (a.pkg != null ? "   " + a.pkg : ""), 10.5f, Hud.FAINT, Hud.COND));
            row.addView(mid, weight(1));
            appList.addView(row, mw());
        }
    }

    // ------------------------------------------------------------------ página HOTSPOT
    private LinearLayout buildHotspot() {
        LinearLayout c = vbox();
        LinearLayout lv = panel(c, "hotspot ao vivo", Hud.LIME);
        LinearLayout big = hbox();
        LinearLayout b1 = vbox();
        b1.addView(label("para os clientes ↓", Hud.DIM));
        hsOutBig = text("—", 26, Hud.LIME, Hud.MONO_B);
        hsOutBig.setShadowLayer(dp(10), 0, 0, Hud.a(Hud.LIME, 130));
        b1.addView(hsOutBig);
        big.addView(b1, weight(1));
        LinearLayout b2 = vbox();
        b2.addView(label("dos clientes ↑", Hud.DIM));
        hsInBig = text("—", 26, Hud.AMBER, Hud.MONO_B);
        b2.addView(hsInBig);
        big.addView(b2, weight(1));
        lv.addView(big, mw());
        space(lv, 10);
        hsGraph = new Views.Graph(this);
        hsGraph.style(new int[]{Hud.LIME, Hud.AMBER}, new boolean[]{true, false}, null);
        lv.addView(hsGraph, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));
        space(lv, 10);
        hsIfaces = text("", 12, Hud.TXT, Hud.MONO_B);
        hsIfaces.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lv.addView(hsIfaces);
        space(lv, 8);
        hsClients = text("", 12, Hud.DIM, Hud.COND);
        lv.addView(hsClients);

        LinearLayout tp = panel(c, "totais do hotspot (dados móveis)", Hud.LIME);
        LinearLayout t1 = hbox();
        hsToday = stat(t1, "hoje", Hud.LIME);
        hsCycle = stat(t1, "este ciclo", Hud.LIME);
        tp.addView(t1, mw());

        LinearLayout dpn = panel(c, "últimos 31 dias", Hud.LIME);
        hsBars = new Views.Bars(this);
        hsBars.colors(Hud.LIME, Hud.AMBER);
        hsBars.listener(this::selectHs);
        dpn.addView(hsBars, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(170)));
        space(dpn, 10);
        hsSel = text("", 14, Hud.TXT, Hud.COND_B);
        dpn.addView(hsSel);
        space(dpn, 4);
        dpn.addView(legend(new String[]{"↓ clientes descarregaram", "↑ enviaram"}, new int[]{Hud.LIME, Hud.AMBER}));

        LinearLayout np = panel(c, "como é medido", Hud.BLUE);
        np.addView(text("Ao vivo: contadores das interfaces de partilha (Wi-Fi e USB) mais os contadores BPF do serviço "
                + "de tethering, onde fica o tráfego que o Android acelera e que não passa pelos contadores normais. "
                + "Totais e histórico: registo interno do Android (UID de ancoragem), que inclui os dias anteriores à instalação.",
                12, Hud.DIM, Hud.COND));
        return c;
    }

    private void loadHotspot() {
        if (!UsageRepo.hasAccess(this)) {
            hsSel.setText("Sem acesso a dados de utilização.");
            return;
        }
        final int cd = Prefs.cycleDay(this);
        exec.execute(() -> {
            long now = System.currentTimeMillis();
            long d0 = Period.dayStart(now), cy = Period.cycleStart(now, cd);
            long[] today = UsageRepo.uid(this, MOBILE, UsageRepo.UID_TETHERING, d0, now);
            long[] cyc = UsageRepo.uid(this, MOBILE, UsageRepo.UID_TETHERING, cy, now);
            long[] st = Period.days(31, now);
            long[][] daily = UsageRepo.uidDaily(this, MOBILE, UsageRepo.UID_TETHERING, st, now);
            String[] lab = new String[st.length];
            for (int i = 0; i < st.length; i++) lab[i] = fDd.format(new Date(st[i]));
            h.post(() -> {
                hsToday.setText(today == null ? "—" : Fmt.bytes(today[0] + today[1]));
                hsCycle.setText(cyc == null ? "—" : Fmt.bytes(cyc[0] + cyc[1]));
                if (daily != null) {
                    hStarts = st; hRx = daily[0]; hTx = daily[1];
                    hsBars.set(hRx, hTx, lab, 5);
                    hsBars.select(st.length - 1);
                    selectHs(st.length - 1);
                }
            });
        });
    }

    private void selectHs(int i) {
        if (i < 0 || i >= hStarts.length) return;
        String d = fDay.format(new Date(hStarts[i]));
        d = Character.toUpperCase(d.charAt(0)) + d.substring(1);
        hsSel.setText(d + "\n↓ " + Fmt.bytes(hRx[i]) + "   ↑ " + Fmt.bytes(hTx[i]) + "   Σ " + Fmt.bytes(hRx[i] + hTx[i]));
    }
}
