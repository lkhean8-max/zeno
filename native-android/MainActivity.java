package com.zeno.vpn;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(V2RayPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
