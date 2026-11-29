package com.zeno.vpn;

import android.content.Intent;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;
import libv2ray.Libv2ray;
import libv2ray.V2RayPoint;
import libv2ray.V2RayVPNServiceSupportsSet;

public class ZenoVpnService extends VpnService {
    private ParcelFileDescriptor vpnInterface = null;
    private V2RayPoint v2rayPoint;

    @Override
    public void onCreate() {
        super.onCreate();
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
        String configUrl = intent != null ? intent.getStringExtra("CONFIG_URL") : "";
        startVpn(configUrl);
        return START_STICKY;
    }

    private void startVpn(String configUrl) {
        if (vpnInterface != null) return;
        Builder builder = new Builder();
        builder.setSession("ZENO VPN")
               .addAddress("10.0.0.2", 32)
               .addDnsServer("1.1.1.1")
               .addRoute("0.0.0.0", 0)
               .setMtu(1500);
        vpnInterface = builder.establish();
    }

    private void stopVpn() {
        try {
            if (v2rayPoint != null && v2rayPoint.getIsRunning()) {
                v2rayPoint.stopLoop();
            }
            if (vpnInterface != null) {
                vpnInterface.close();
                vpnInterface = null;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        stopSelf();
    }
}
