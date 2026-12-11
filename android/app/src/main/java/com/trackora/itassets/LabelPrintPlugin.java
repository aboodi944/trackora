package com.trackora.itassets;

import android.app.Activity;
import android.content.Context;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "LabelPrint")
public class LabelPrintPlugin extends Plugin {
    private WebView activePrintWebView;

    @PluginMethod
    public void printHtml(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Android activity unavailable for printing.");
            return;
        }

        final String html = call.getString("html", "");
        final String jobName = call.getString("jobName", "Trackora Asset Label");
        if (html == null || html.trim().isEmpty()) {
            call.reject("No printable label content supplied.");
            return;
        }

        activity.runOnUiThread(() -> {
            try {
                WebView printWebView = new WebView(activity);
                printWebView.getSettings().setJavaScriptEnabled(false);
                printWebView.getSettings().setAllowFileAccess(false);
                printWebView.getSettings().setAllowContentAccess(false);
                printWebView.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                        return true;
                    }

                    @Override
                    public void onPageFinished(WebView view, String url) {
                        try {
                            PrintManager printManager = (PrintManager) activity.getSystemService(Context.PRINT_SERVICE);
                            if (printManager == null) {
                                call.reject("Android Print service is unavailable on this device.");
                                return;
                            }
                            PrintDocumentAdapter printAdapter = view.createPrintDocumentAdapter(jobName);
                            printManager.print(jobName, printAdapter, new PrintAttributes.Builder().build());
                            call.resolve(new JSObject().put("started", true));
                        } catch (Exception err) {
                            call.reject("Unable to launch Android print dialog.", err);
                        } finally {
                            activePrintWebView = null;
                        }
                    }
                });
                activePrintWebView = printWebView;
                printWebView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
            } catch (Exception err) {
                activePrintWebView = null;
                call.reject("Failed to prepare label for Android printing.", err);
            }
        });
    }
}
