package com.trackora.itassets;

import android.app.Activity;
import android.os.CancellationSignal;
import androidx.annotation.NonNull;
import androidx.credentials.ClearCredentialStateRequest;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.ClearCredentialException;
import androidx.credentials.exceptions.GetCredentialCancellationException;
import androidx.credentials.exceptions.GetCredentialException;
import androidx.credentials.exceptions.NoCredentialException;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.android.libraries.identity.googleid.GetGoogleIdOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "GoogleAuth")
public class GoogleAuthPlugin extends Plugin {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @PluginMethod
    public void signIn(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.reject("Android activity unavailable for Google Sign-In.");
            return;
        }

        String serverClientId = call.getString("serverClientId");
        if (serverClientId == null || serverClientId.trim().isEmpty()) {
            call.reject("Missing OAuth Web Client ID for Google Sign-In.");
            return;
        }

        boolean filterByAuthorized = Boolean.TRUE.equals(call.getBoolean("filterByAuthorizedAccounts", false));

        GetGoogleIdOption googleIdOption = new GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(filterByAuthorized)
            .setServerClientId(serverClientId.trim())
            .setAutoSelectEnabled(false)
            .build();

        GetCredentialRequest request = new GetCredentialRequest.Builder()
            .addCredentialOption(googleIdOption)
            .build();

        CredentialManager credentialManager = CredentialManager.create(activity);
        credentialManager.getCredentialAsync(
            activity,
            request,
            new CancellationSignal(),
            executor,
            new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                @Override
                public void onResult(@NonNull GetCredentialResponse result) {
                    Credential credential = result.getCredential();
                    if (credential instanceof CustomCredential
                        && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
                        try {
                            GoogleIdTokenCredential googleCred = GoogleIdTokenCredential.createFrom(credential.getData());
                            JSObject payload = new JSObject();
                            payload.put("idToken", googleCred.getIdToken());
                            payload.put("email", googleCred.getId());
                            if (googleCred.getDisplayName() != null) {
                                payload.put("displayName", googleCred.getDisplayName());
                            }
                            if (googleCred.getProfilePictureUri() != null) {
                                payload.put("photoUrl", googleCred.getProfilePictureUri().toString());
                            }
                            call.resolve(payload);
                        } catch (GoogleIdTokenParsingException e) {
                            call.reject("Invalid Google ID token received from Credential Manager.", e);
                        }
                    } else {
                        call.reject("Unsupported credential type returned by Android Credential Manager.");
                    }
                }

                @Override
                public void onError(@NonNull GetCredentialException e) {
                    if (e instanceof GetCredentialCancellationException) {
                        call.reject("Google Sign-In was canceled.");
                    } else if (e instanceof NoCredentialException) {
                        call.reject(
                            "No eligible Google account found for Credential Manager. Ensure a Google account is signed in on this device and the Android app SHA-1 fingerprint is registered in Firebase Auth / Google Cloud OAuth."
                        );
                    } else {
                        String msg = e.getMessage();
                        call.reject(msg != null && !msg.isEmpty() ? msg : "Google Sign-In failed on Android.");
                    }
                }
            }
        );
    }

    @PluginMethod
    public void signOut(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null) {
            call.resolve(new JSObject().put("cleared", true));
            return;
        }
        CredentialManager credentialManager = CredentialManager.create(activity);
        credentialManager.clearCredentialStateAsync(
            new ClearCredentialStateRequest(),
            new CancellationSignal(),
            executor,
            new CredentialManagerCallback<Void, ClearCredentialException>() {
                @Override
                public void onResult(Void unused) {
                    call.resolve(new JSObject().put("cleared", true));
                }

                @Override
                public void onError(@NonNull ClearCredentialException e) {
                    call.resolve(new JSObject().put("cleared", false));
                }
            }
        );
    }
}
