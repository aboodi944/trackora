package com.trackora.itassets;

import android.app.Activity;
import android.content.Intent;
import androidx.activity.result.ActivityResult;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.JSObject;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

@CapacitorPlugin(name = "BackupFile")
public class BackupFilePlugin extends Plugin {
    @PluginMethod
    public void save(PluginCall call) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        String name = call.getString("name", "trackora_fleet.xlsx");
        if (name.endsWith(".xlsx")) {
            intent.setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        } else {
            intent.setType("application/json");
        }
        intent.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(call, intent, "completeSave");
    }

    @ActivityCallback
    private void completeSave(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null
                || result.getData().getData() == null) {
            call.resolve(new JSObject().put("saved", false));
            return;
        }
        try (OutputStream out = getContext().getContentResolver().openOutputStream(result.getData().getData(), "wt")) {
            if (out == null) throw new IllegalStateException("Cannot open the selected file");
            String base64 = call.getString("base64");
            if (base64 != null) {
                byte[] bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT);
                out.write(bytes);
            } else {
                out.write(call.getString("json", "").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception error) {
            call.reject("Could not save the file.", error);
            return;
        }
        call.resolve(new JSObject().put("saved", true));
    }
}
