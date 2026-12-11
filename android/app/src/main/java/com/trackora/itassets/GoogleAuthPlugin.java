package com.trackora.itassets;

import android.app.Activity;
import android.os.CancellationSignal;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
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
import androidx.credentials.exceptions.GetCredentialInterruptedException;
import androidx.credentials.exceptions.NoCredentialException;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

@CapacitorPlugin(name = "GoogleAuth")
public class GoogleAuthPlugin extends Plugin {
    private final AtomicBoolean signInInFlight = new AtomicBoolean(false);
    private CancellationSignal activeCancellationSignal = null;

    @Override
    protected void handleOnDestroy() {
        if (activeCancellationSignal != null) {
            try {
                activeCancellationSignal.cancel();
            } catch (Exception ignored) {
                // Ignore cancellation cleanup failure on destroy
            }
            activeCancellationSignal = null;
        }
        signInInFlight.set(false);
        super.handleOnDestroy();
    }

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

    private void resolveOnce(PluginCall call, JSObject payload) {
        activeCancellationSignal = null;
        signInInFlight.set(false);
        call.resolve(payload);
    }

    private void rejectOnce(PluginCall call, String message, String code) {
        activeCancellationSignal = null;
        signInInFlight.set(false);
        call.reject(message, code);
    }

    private void handleCredentialResponse(@NonNull GetCredentialResponse result, PluginCall call) {
        Credential credential = result.getCredential();
        if (credential instanceof CustomCredential
            && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
            try {
                GoogleIdTokenCredential googleCred = GoogleIdTokenCredential.createFrom(credential.getData());
                String idToken = googleCred.getIdToken();
                if (idToken == null || idToken.trim().isEmpty()) {
                    rejectOnce(
                        call,
                        "Empty Google ID token received from Credential Manager.",
                        "INVALID_TOKEN"
                    );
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
                resolveOnce(call, payload);
            } catch (Exception e) {
                rejectOnce(
                    call,
                    "Invalid Google ID token received from Credential Manager.",
                    "INVALID_TOKEN"
                );
            }
        } else {
            rejectOnce(
                call,
                "Unsupported credential type returned by Android Credential Manager.",
                "UNSUPPORTED_CREDENTIAL"
            );
        }
    }

    @PluginMethod
    public void signIn(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            call.reject("Android activity unavailable for Google Sign-In.", "ACTIVITY_UNAVAILABLE");
            return;
        }

        String serverClientId = resolveWebClientId(activity, call);
        if (serverClientId.isEmpty() || !serverClientId.endsWith(".apps.googleusercontent.com")) {
            call.reject("Missing or invalid OAuth Web Client ID for Google Sign-In.", "CONFIG_ERROR");
            return;
        }

        if (!signInInFlight.compareAndSet(false, true)) {
            call.reject("Google Sign-In is already in progress.", "IN_PROGRESS");
            return;
        }

        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                rejectOnce(
                    call,
                    "Android activity closed before Google Sign-In started.",
                    "ACTIVITY_UNAVAILABLE"
                );
                return;
            }

            try {
                GetSignInWithGoogleOption signInOption =
                    new GetSignInWithGoogleOption.Builder(serverClientId).build();
                GetCredentialRequest request = new GetCredentialRequest.Builder()
                    .addCredentialOption(signInOption)
                    .build();

                CancellationSignal signal = new CancellationSignal();
                activeCancellationSignal = signal;

                Executor mainExecutor = ContextCompat.getMainExecutor(activity);
                CredentialManager credentialManager = CredentialManager.create(activity);

                credentialManager.getCredentialAsync(
                    activity,
                    request,
                    signal,
                    mainExecutor,
                    new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                        @Override
                        public void onResult(@NonNull GetCredentialResponse result) {
                            handleCredentialResponse(result, call);
                        }

                        @Override
                        public void onError(@NonNull GetCredentialException e) {
                            if (e instanceof GetCredentialCancellationException) {
                                rejectOnce(call, "Google Sign-In was canceled.", "CANCELED");
                            } else if (e instanceof GetCredentialInterruptedException) {
                                rejectOnce(
                                    call,
                                    "Google Sign-In was interrupted. Please try again.",
                                    "INTERRUPTED"
                                );
                            } else if (e instanceof NoCredentialException) {
                                rejectOnce(
                                    call,
                                    "No Google account is available on this device or Play Services needs updating. Check your Google account and app signing key.",
                                    "NO_CREDENTIAL"
                                );
                            } else {
                                String msg = e.getMessage();
                                rejectOnce(
                                    call,
                                    msg != null && !msg.isEmpty() ? msg : "Google Sign-In failed on Android.",
                                    "CREDENTIAL_ERROR"
                                );
                            }
                        }
                    }
                );
            } catch (Exception e) {
                String msg = e.getMessage();
                rejectOnce(
                    call,
                    msg != null && !msg.isEmpty() ? msg : "Unable to launch Android Google account chooser.",
                    "LAUNCH_FAILED"
                );
            }
        });
    }

    @PluginMethod
    public void cancelSignIn(PluginCall call) {
        if (activeCancellationSignal != null) {
            try {
                activeCancellationSignal.cancel();
            } catch (Exception ignored) {
                // Ignore cancellation errors
            }
            activeCancellationSignal = null;
        }
        signInInFlight.set(false);
        call.resolve(new JSObject().put("canceled", true));
    }

    @PluginMethod
    public void signOut(PluginCall call) {
        Activity activity = getActivity();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            call.resolve(new JSObject().put("cleared", true));
            return;
        }
        activity.runOnUiThread(() -> {
            Executor mainExecutor = ContextCompat.getMainExecutor(activity);
            CredentialManager credentialManager = CredentialManager.create(activity);
            credentialManager.clearCredentialStateAsync(
                new ClearCredentialStateRequest(),
                new CancellationSignal(),
                mainExecutor,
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
        });
    }
}
