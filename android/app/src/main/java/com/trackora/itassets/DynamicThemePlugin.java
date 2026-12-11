package com.trackora.itassets;

import android.content.Context;
import android.os.Build;
import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "DynamicTheme")
public class DynamicThemePlugin extends Plugin {
    private static String toHexColor(int colorInt) {
        return String.format("#%06X", (0xFFFFFF & colorInt));
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private JSObject readAndroid12Palette(Context context) {
        JSObject palette = new JSObject();
        palette.put("accent600", toHexColor(ContextCompat.getColor(context, android.R.color.system_accent1_600)));
        palette.put("accent700", toHexColor(ContextCompat.getColor(context, android.R.color.system_accent1_700)));
        palette.put("accent800", toHexColor(ContextCompat.getColor(context, android.R.color.system_accent1_800)));
        palette.put("accent900", toHexColor(ContextCompat.getColor(context, android.R.color.system_accent1_900)));
        palette.put("accent200", toHexColor(ContextCompat.getColor(context, android.R.color.system_accent1_200)));
        palette.put("accent100", toHexColor(ContextCompat.getColor(context, android.R.color.system_accent1_100)));
        palette.put("accent50", toHexColor(ContextCompat.getColor(context, android.R.color.system_accent1_50)));
        palette.put("neutral10", toHexColor(ContextCompat.getColor(context, android.R.color.system_neutral1_10)));
        palette.put("neutral50", toHexColor(ContextCompat.getColor(context, android.R.color.system_neutral1_50)));
        palette.put("neutral100", toHexColor(ContextCompat.getColor(context, android.R.color.system_neutral1_100)));
        palette.put("neutral900", toHexColor(ContextCompat.getColor(context, android.R.color.system_neutral1_900)));
        palette.put("neutral800", toHexColor(ContextCompat.getColor(context, android.R.color.system_neutral1_800)));
        palette.put("neutral700", toHexColor(ContextCompat.getColor(context, android.R.color.system_neutral1_700)));
        return palette;
    }

    @PluginMethod
    public void getSystemPalette(PluginCall call) {
        JSObject result = new JSObject();
        Context context = getContext();
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            result.put("supported", false);
            result.put("sdkInt", Build.VERSION.SDK_INT);
            call.resolve(result);
            return;
        }

        try {
            result.put("supported", true);
            result.put("sdkInt", Build.VERSION.SDK_INT);
            result.put("palette", readAndroid12Palette(context));
            call.resolve(result);
        } catch (Exception e) {
            result.put("supported", false);
            result.put("sdkInt", Build.VERSION.SDK_INT);
            call.resolve(result);
        }
    }
}
