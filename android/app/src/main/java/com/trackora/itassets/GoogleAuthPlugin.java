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
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "GoogleAuth")
public class GoogleAuthPlugin extends Plugin {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private String resolveWebClientId(Activity activity, PluginCall call) {
        String fromCall = call.getString("serverClientId");
        if (fromCall != null && !fromCall.trim().isEmpty()) {
            return fromCall.trim();
        }
        int resId = activity
            .getResources()
            .getIdentifier("default_web_client_id", "string", activity.getPackageName());
        if (resId != 0) {
            String fromRes = activity.getString(resId);
            if (fromRes != null && !fromRes.trim().isEmpty()) {
                return fromRes.trim();
            }
        }
        return "";
    }

    private void handleCredentialResponse(@NonNull GetCredentialResponse result, PluginCall call) {
        Credential credential = result.getCredential();
        if (credential instanceof CustomCredential
            && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
            try {
                GoogleIdTokenCredential googleCred = GoogleIdTokenCredential.createFrom(credential.getData());
                String idToken = googleCred.getIdToken();
                if (idToken == null || idToken.trim().isEmpty()) {
                    call.reject("Empty Google ID token received from Credential Manager.");
                    return;
                }
                JSObject payload = new JSObject();
                payload.put("idToken", idToken);
                payload.put("email", googleCred.getId());
                if (googleCred.getDisplayName() != null) {
                    payload.put("displayName", googleCred.getDisplayName());
                }
                if (googleCred.getProfilePictureUri() != null) {
                    payload.put("photoUrl", googleCred.getProfilePictureUri().toString());
                }
                call.resolve(payload);
            } catch (Exception e) {
                call.reject("Invalid Google ID token received from Credential Manager.", e);
            }
        } else {
            call.reject("Unsupported credential type returned by Android Credential Manager.");
        }
    }

    private void launchSignInWithGoogleFallback(
        Activity activity,
        String serverClientId,
        PluginCall call
    ) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            call.reject("Android activity closed before Google Sign-In completed.");
            return;
        }

        GetSignInWithGoogleOption signInOption = new GetSignInWithGoogleOption.Builder(serverClientId).build();
        GetCredentialRequest fallbackRequest = new GetCredentialRequest.Builder()
            .addCredentialOption(signInOption)
            .build();

        CredentialManager credentialManager = CredentialManager.create(activity);
        credentialManager.getCredentialAsync(
            activity,
            fallbackRequest,
            new CancellationSignal(),
            executor,
            new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                @Override
                public void onResult(@NonNull GetCredentialResponse result) {
                    handleCredentialResponse(result, call);
                }

                @Override
                public void onError(@NonNull GetCredentialException e) {
                    if (e instanceof GetCredentialCancellationException) {
                        call.reject("Google Sign-In was canceled.");
                    } else if (e instanceof NoCredentialException) {
                        call.reject(
                            "No eligible Google account found for Credential Manager. Ensure a Google account is signed in on this device and the app signing SHA-1 is registered in Firebase Console."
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
    public void signIn(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            call.reject("Android activity unavailable for Google Sign-In.");
            return;
        }

        String serverClientId = resolveWebClientId(activity, call);
        if (serverClientId.isEmpty()) {
            call.reject("Missing OAuth Web Client ID for Google Sign-In.");
            return;
        }

        boolean filterByAuthorized = Boolean.TRUE.equals(call.getBoolean("filterByAuthorizedAccounts", false));

        GetGoogleIdOption googleIdOption = new GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(filterByAuthorized)
            .setServerClientId(serverClientId)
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
                    handleCredentialResponse(result, call);
                }

                @Override
                public void onError(@NonNull GetCredentialException e) {
                    if (e instanceof GetCredentialCancellationException) {
                        call.reject("Google Sign-In was canceled.");
                    } else if (e instanceof NoCredentialException) {
                        // Fall back to explicit Sign-In-With-Google sheet (bypasses One Tap cooldowns on Samsung/Android)
                        activity.runOnUiThread(() ->
                            launchSignInWithGoogleFallback(activity, serverClientId, call)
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
