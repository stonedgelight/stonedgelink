package com.stonedge.link;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;

/** Serviço em primeiro plano: mede, regista por minuto e mostra o download móvel na barra de estado. */
public class MeterService extends Service implements Sampler.MinuteSink {
    static final String CH = "barra";
    static final int NID = 1;
    static volatile MeterService inst;
    static volatile boolean uiVisible;
    static volatile boolean running;

    private HandlerThread ht;
    private Handler h;
    private NotificationManager nm;
    private Notification.Builder nb;
    private volatile boolean screenOn = true;
    private long lastToday;
    private volatile long todayMobile = -1;
    private String lastKey = "";

    private final Runnable loop = new Runnable() {
        @Override public void run() {
            try { step(); } catch (Throwable ignored) {}
            h.postDelayed(this, interval());
        }
    };

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            screenOn = Intent.ACTION_SCREEN_ON.equals(i.getAction());
            poke();
        }
    };

    static void start(Context c) {
        try { c.startForegroundService(new Intent(c, MeterService.class)); } catch (Exception ignored) {}
    }

    static void poke() {
        MeterService s = inst;
        if (s != null && s.h != null) {
            s.h.removeCallbacks(s.loop);
            s.h.post(s.loop);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        Hud.init(this);
        Fmt.bits = Prefs.bits(this);
        nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "Velocidade na barra de estado", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("Download pelos dados móveis em tempo real");
        ch.setSound(null, null);
        ch.enableVibration(false);
        ch.enableLights(false);
        ch.setShowBadge(false);
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(ch);

        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nb = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("StonedgeLink")
                .setContentText("A medir…")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_STATUS)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setColor(0xFF06296E)
                .setColorized(true) // notificações colorizadas de serviços ficam à frente na ordem (e na barra)
                .setContentIntent(pi)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        Notification n = nb.build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(NID, n);

        Radio.get(this).start();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        registerReceiver(screen, f, Context.RECEIVER_NOT_EXPORTED);
        try { screenOn = getSystemService(PowerManager.class).isInteractive(); } catch (Exception ignored) {}

        ht = new HandlerThread("medidor");
        ht.start();
        h = new Handler(ht.getLooper());
        inst = this;
        running = true;
        h.post(loop);
    }

    private int interval() {
        int r = Prefs.refresh(this);
        if (uiVisible || screenOn) return r;
        return 15000; // ecrã desligado: continua a registar, com menos gasto de bateria
    }

    private void step() {
        Radio r = Radio.get(this);
        r.poll();
        Sampler.get().tick(r.networkIfaceNames(), this);
        long now = System.currentTimeMillis();
        if (screenOn && now - lastToday > 60000) {
            lastToday = now;
            long[] t = UsageRepo.device(this, ConnectivityManager.TYPE_MOBILE, Period.dayStart(now), now);
            todayMobile = t == null ? -1 : t[0] + t[1];
        }
        if (screenOn || uiVisible) updateNotification();
    }

    private void updateNotification() {
        Sampler s = Sampler.get();
        Radio r = Radio.get(this);
        String[] ip = Fmt.iconParts(s.down);
        String title = "↓ " + Fmt.rate(s.down) + "     ↑ " + Fmt.rate(s.up);
        StringBuilder t = new StringBuilder(r.typeLabel());
        if (s.tetherActive) t.append("  ·  Hotspot ↓ ").append(Fmt.rate(s.hsOut));
        if (todayMobile >= 0) t.append("  ·  Hoje ").append(Fmt.bytes(todayMobile));
        String text = t.toString();
        String key = ip[0] + ip[1] + title + text;
        if (key.equals(lastKey)) return;
        lastKey = key;
        nb.setSmallIcon(Icon.createWithBitmap(IconRenderer.render(ip[0], ip[1])));
        nb.setContentTitle(title);
        nb.setContentText(text);
        try { nm.notify(NID, nb.build()); } catch (Exception ignored) {}
    }

    @Override public void onMinute(long minuteMs, long rx, long tx, long hOut, long hIn, double pd, double pu) {
        LogDb.get(this).add(minuteMs, rx, tx, hOut, hIn, pd, pu, Radio.get(this).typeLabel());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        inst = null;
        try { unregisterReceiver(screen); } catch (Exception ignored) {}
        if (h != null) h.removeCallbacksAndMessages(null);
        if (ht != null) ht.quitSafely();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
