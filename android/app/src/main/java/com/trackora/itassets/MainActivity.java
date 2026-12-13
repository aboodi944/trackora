package com.trackora.itassets;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(android.os.Bundle savedInstanceState) {
        setTheme(R.style.AppTheme_NoActionBar);
        registerPlugin(BackupFilePlugin.class);
        registerPlugin(DynamicThemePlugin.class);
        registerPlugin(GoogleAuthPlugin.class);
        registerPlugin(LabelPrintPlugin.class);
        registerPlugin(RegionLocalePlugin.class);
        super.onCreate(savedInstanceState);
    }
}
