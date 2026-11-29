package com.zeno.vpn;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "V2RayPlugin")
public class V2RayPlugin extends Plugin {
    private static final int VPN_REQUEST_CODE = 1001;
    private String pendingConfigUrl = "";

    @PluginMethod
    public void startVpn(PluginCall call) {
        String url = call.getString("url", "");
        this.pendingConfigUrl = url;

        Intent intent = VpnService.prepare(getContext());
        if (intent != null) {
            startActivityForResult(call, intent, VPN_REQUEST_CODE);
        } else {
            launchVpnService(url);
            call.resolve();
        }
    }

    @PluginMethod
    public void stopVpn(PluginCall call) {
        Intent intent = new Intent(getContext(), ZenoVpnService.class);
        intent.setAction("STOP");
        getContext().startService(intent);
        call.resolve();
    }

    private void launchVpnService(String url) {
        Intent intent = new Intent(getContext(), ZenoVpnService.class);
        intent.setAction("START");
        intent.putExtra("CONFIG_URL", url);
        getContext().startService(intent);
    }
}
