package com.zeno.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import libv2ray.Libv2ray;
import libv2ray.V2RayPoint;
import libv2ray.V2RayVPNServiceSupportsSet;

public class ZenoVpnService extends VpnService {
    private static final String CHANNEL_ID = "zeno_vpn_channel";
    private static final int NOTIF_ID = 101;
    private ParcelFileDescriptor vpnInterface = null;
    private V2RayPoint v2rayPoint;
    private Handler handler = new Handler(Looper.getMainLooper());
    private long rxBytes = 0, txBytes = 0;
    private String currentServerName = "ZENO VLESS";

    private final Runnable statsRunnable = new Runnable() {
        @Override
        public void run() {
            if (vpnInterface != null && v2rayPoint != null && v2rayPoint.getIsRunning()) {
                long down = v2rayPoint.queryStats("proxy", "downlink");
                long up = v2rayPoint.queryStats("proxy", "uplink");
                updateNotification("Connected • " + currentServerName, "⬇ " + formatSpeed(down) + "  |  ⬆ " + formatSpeed(up));
                handler.postDelayed(this, 1000);
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        Libv2ray.initV2Env(getFilesDir().getAbsolutePath(), "");
        v2rayPoint = Libv2ray.newV2RayPoint(new V2RayVPNServiceSupportsSet() {
            @Override public long onEmitStatus(long l, String s) { return 0; }
            @Override public long prepare() { return 0; }
            @Override public boolean protect(long fd) { return ZenoVpnService.this.protect((int) fd); }
            @Override public long setup(String s) { return 0; }
            @Override public long shutdown() { return 0; }
        }, false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopVpn();
            return START_NOT_STICKY;
        }
        String rawUrl = intent != null ? intent.getStringExtra("CONFIG_URL") : "";
        startVpn(rawUrl);
        return START_STICKY;
    }

    private void startVpn(String rawUrl) {
        if (vpnInterface != null) stopVpn();
        try {
            String jsonConfig = buildXrayConfigFromUrl(rawUrl);
            startForeground(NOTIF_ID, buildNotification("Connecting...", currentServerName));

            Builder builder = new Builder();
            builder.setSession("ZENO VPN")
                   .addAddress("10.0.0.2", 32)
                   .addDnsServer("1.1.1.1")
                   .addDnsServer("8.8.8.8")
                   .addRoute("0.0.0.0", 0)
                   .setMtu(1500);
            try { builder.addDisallowedApplication(getPackageName()); } catch (Exception ignored) {}

            vpnInterface = builder.establish();
            if (vpnInterface != null) {
                v2rayPoint.setConfigureFileContent(jsonConfig);
                v2rayPoint.setDomainName("127.0.0.1:10808");
                v2rayPoint.runLoop(false);
                updateNotification("Connected • " + currentServerName, "⬇ 0 KB/s  |  ⬆ 0 KB/s");
                handler.postDelayed(statsRunnable, 1000);
            }
        } catch (Exception e) {
            e.printStackTrace();
            stopVpn();
        }
    }

    private String buildXrayConfigFromUrl(String rawUrl) throws Exception {
        Uri uri = Uri.parse(rawUrl);
        String uuid = uri.getUserInfo() != null ? uri.getUserInfo() : "";
        String host = uri.getHost() != null ? uri.getHost() : "";
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        if (uri.getFragment() != null) currentServerName = Uri.decode(uri.getFragment());

        String type = uri.getQueryParameter("type") != null ? uri.getQueryParameter("type") : "ws";
        String security = uri.getQueryParameter("security") != null ? uri.getQueryParameter("security") : "tls";
        String sni = uri.getQueryParameter("sni") != null ? uri.getQueryParameter("sni") : host;
        String path = uri.getQueryParameter("path") != null ? uri.getQueryParameter("path") : "/";
        String hostHeader = uri.getQueryParameter("host") != null ? uri.getQueryParameter("host") : sni;

        JSONObject root = new JSONObject();
        JSONArray inbounds = new JSONArray();
        JSONObject socksIn = new JSONObject();
        socksIn.put("tag", "socks");
        socksIn.put("port", 10808);
        socksIn.put("listen", "127.0.0.1");
        socksIn.put("protocol", "socks");
        socksIn.put("settings", new JSONObject().put("udp", true));
        inbounds.put(socksIn);
        root.put("inbounds", inbounds);

        JSONArray outbounds = new JSONArray();
        JSONObject vlessOut = new JSONObject();
        vlessOut.put("tag", "proxy");
        vlessOut.put("protocol", "vless");

        JSONObject user = new JSONObject().put("id", uuid).put("encryption", "none");
        JSONObject vnextItem = new JSONObject().put("address", host).put("port", port).put("users", new JSONArray().put(user));
        vlessOut.put("settings", new JSONObject().put("vnext", new JSONArray().put(vnextItem)));

        JSONObject stream = new JSONObject().put("network", type).put("security", security);
        if ("tls".equals(security)) {
            stream.put("tlsSettings", new JSONObject().put("serverName", sni).put("allowInsecure", true));
        }
        if ("ws".equals(type)) {
            stream.put("wsSettings", new JSONObject().put("path", path).put("headers", new JSONObject().put("Host", hostHeader)));
        }
        vlessOut.put("streamSettings", stream);
        outbounds.put(vlessOut);
        outbounds.put(new JSONObject().put("tag", "direct").put("protocol", "freedom"));
        root.put("outbounds", outbounds);
        root.put("stats", new JSONObject());
        return root.toString();
    }

    private void stopVpn() {
        handler.removeCallbacks(statsRunnable);
        try {
            if (v2rayPoint != null && v2rayPoint.getIsRunning()) v2rayPoint.stopLoop();
            if (vpnInterface != null) { vpnInterface.close(); vpnInterface = null; }
        } catch (Exception ignored) {}
        stopForeground(true);
        stopSelf();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "ZENO VPN Status", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String title, String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder nb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return nb.setContentTitle(title)
                 .setContentText(text)
                 .setSmallIcon(android.R.drawable.ic_lock_lock)
                 .setContentIntent(pi)
                 .setOngoing(true)
                 .build();
    }

    private void updateNotification(String title, String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(title, text));
    }

    private String formatSpeed(long bytes) {
        if (bytes < 1024) return bytes + " B/s";
        if (bytes < 1048576) return String.format("%.1f KB/s", bytes / 1024.0);
        return String.format("%.1f MB/s", bytes / 1048576.0);
    }
}
