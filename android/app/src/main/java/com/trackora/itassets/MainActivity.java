package com.trackora.itassets;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(android.os.Bundle savedInstanceState) {
        registerPlugin(BackupFilePlugin.class);
        registerPlugin(GoogleAuthPlugin.class);
        registerPlugin(LabelPrintPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
