package com.trackora.itassets;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.Currency;
import java.util.Locale;

@CapacitorPlugin(name = "RegionLocale")
public class RegionLocalePlugin extends Plugin {

    @PluginMethod
    public void getDeviceCurrencyCode(PluginCall call) {
        try {
            Locale locale = android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0);
            Currency currency = Currency.getInstance(locale);
            String currencyCode = currency != null ? currency.getCurrencyCode() : "USD";
            JSObject ret = new JSObject();
            ret.put("currencyCode", currencyCode);
            ret.put("locale", locale.toString());
            call.resolve(ret);
        } catch (Exception e) {
            JSObject ret = new JSObject();
            ret.put("currencyCode", "USD");
            ret.put("locale", Locale.getDefault().toString());
            call.resolve(ret);
        }
    }
}
