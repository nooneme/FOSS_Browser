package de.baumann.browser.password;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import android.webkit.WebView;

import androidx.appcompat.app.AlertDialog;
import androidx.webkit.ScriptHandler;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import de.baumann.browser.R;
import de.baumann.browser.unit.HelperUtils;
import de.baumann.browser.view.CatToast;
import de.baumann.browser.view.NinjaWebView;

/**
 * Coordinates saving and filling passwords between the native UI and page JavaScript.
 */
public final class PasswordManager {

    private static final String TAG = "PasswordManager";
    public static final String BRIDGE_NAME = "FossPmBridge";

    private static final String NEVER_SAVE_PREFS = "password_prefs";
    private static final String KEY_NEVER_ORIGINS = "never_save_origins";
    private static final String SCRIPT_ASSET = "password_manager.js";

    private static final int MAX_USERNAME_LENGTH = 256;
    private static final int MAX_PASSWORD_LENGTH = 2048;

    private static final WeakHashMap<WebView, ScriptHandler> HANDLERS = new WeakHashMap<>();
    private static final WeakHashMap<WebView, PasswordBridge> BRIDGES = new WeakHashMap<>();
    private static String cachedScript;

    private PasswordManager() {}

    public static void attach(NinjaWebView webView) {
        try {
            PasswordBridge bridge = new PasswordBridge(webView);
            BRIDGES.put(webView, bridge);
            webView.addJavascriptInterface(bridge, BRIDGE_NAME);
        } catch (Exception e) {
            Log.w(TAG, "Could not register password bridge", e);
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                String script = getScript(webView.getContext());
                if (!script.isEmpty()) {
                    ScriptHandler handler = WebViewCompat.addDocumentStartJavaScript(
                            webView, script, Collections.singleton("*"));
                    HANDLERS.put(webView, handler);
                }
            } catch (Exception e) {
                Log.w(TAG, "Could not install document-start password script", e);
            }
        }
    }

    public static void detach(NinjaWebView webView) {
        ScriptHandler handler = HANDLERS.remove(webView);
        if (handler != null && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                handler.remove();
            } catch (Exception ignored) {
            }
        }
        BRIDGES.remove(webView);
        try {
            webView.removeJavascriptInterface(BRIDGE_NAME);
        } catch (Exception ignored) {
        }
    }

    /**
     * Records the origin of the page that is about to load. Used to verify that a
     * save candidate reported from JavaScript really belongs to the loaded page.
     */
    public static void updatePageOrigin(NinjaWebView webView, String url) {
        if (webView == null) return;
        PasswordBridge bridge = BRIDGES.get(webView);
        if (bridge != null) {
            bridge.setPageOrigin(PasswordVault.originFromUrl(url));
        }
    }

    /**
     * Fallback injection for WebViews without document-start script support.
     * The script guards against double execution via {@code window.__fossPm}.
     */
    public static void injectFallback(WebView view) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        try {
            String script = getScript(view.getContext());
            if (!script.isEmpty()) {
                view.evaluateJavascript(script, null);
            }
        } catch (Exception ignored) {
        }
    }

    private static String getScript(Context context) {
        if (cachedScript != null) return cachedScript;
        try (InputStream in = context.getApplicationContext().getAssets().open(SCRIPT_ASSET)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            cachedScript = out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            Log.w(TAG, "Could not read " + SCRIPT_ASSET, e);
            cachedScript = "";
        }
        return cachedScript;
    }

    /**
     * Called from {@link PasswordBridge} on the main thread when a login form was submitted.
     */
    public static void handleSaveCandidate(NinjaWebView webView, String origin,
                                           String username, String password, String pageUrl,
                                           String expectedOrigin) {
        if (webView == null || password == null || password.isEmpty()) return;

        String canonical = PasswordVault.originFromUrl(origin);
        if (canonical == null) canonical = PasswordVault.originFromUrl(pageUrl);
        if (canonical == null) return;

        // The origin must match what the WebView actually loaded - prevents a page
        // from writing credentials for a different website.
        if (expectedOrigin != null && !expectedOrigin.equals(canonical)) return;

        String pageCanonical = PasswordVault.originFromUrl(pageUrl);
        if (pageCanonical != null && !pageCanonical.equals(canonical)) return;

        String user = username == null ? "" : username.trim();
        if (user.length() > MAX_USERNAME_LENGTH) user = user.substring(0, MAX_USERNAME_LENGTH);
        if (password.length() > MAX_PASSWORD_LENGTH) return;

        Activity activity = HelperUtils.getActivity(webView.getContext());
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        SharedPreferences neverPrefs = activity.getSharedPreferences(NEVER_SAVE_PREFS, Context.MODE_PRIVATE);
        Set<String> never = neverPrefs.getStringSet(KEY_NEVER_ORIGINS, Collections.emptySet());
        if (never != null && never.contains(canonical)) return;

        PasswordVault vault = PasswordVault.getInstance(activity);
        PasswordEntry existing = vault.find(canonical, user);
        if (existing != null && password.equals(existing.getPassword())) return;

        final String fOrigin = canonical;
        final String fUsername = user;
        final String fPassword = password;
        final String host = PasswordVault.hostOf(canonical);
        final boolean isUpdate = existing != null;
        String userLabel = fUsername.isEmpty() ? activity.getString(R.string.pw_no_username) : fUsername;
        String message = activity.getString(
                isUpdate ? R.string.pw_update_message : R.string.pw_save_message, host, userLabel);

        new MaterialAlertDialogBuilder(activity)
                .setTitle(isUpdate ? R.string.pw_update_title : R.string.pw_save_title)
                .setMessage(message)
                .setPositiveButton(R.string.pw_save, (dialog, which) -> {
                    PasswordEntry entry = new PasswordEntry(
                            isUpdate ? existing.getId() : 0,
                            fOrigin, fUsername, fPassword, System.currentTimeMillis());
                    vault.save(entry);
                    CatToast.show(activity, isUpdate ? R.string.pw_updated : R.string.pw_saved, 1);
                })
                .setNegativeButton(R.string.app_cancel, null)
                .setNeutralButton(R.string.pw_never, (dialog, which) -> {
                    Set<String> current = new HashSet<>(neverPrefs.getStringSet(KEY_NEVER_ORIGINS, Collections.emptySet()));
                    current.add(fOrigin);
                    neverPrefs.edit().putStringSet(KEY_NEVER_ORIGINS, current).apply();
                })
                .show();
    }

    /**
     * Called from {@link PasswordBridge} on the main thread when the user taps the
     * in-page password chip. The page origin is re-resolved from the WebView URL
     * so a page cannot request credentials for another site.
     */
    public static void requestAutofill(NinjaWebView webView, String requestedOrigin) {
        if (webView == null) return;
        Activity activity = HelperUtils.getActivity(webView.getContext());
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;

        String actual = PasswordVault.originFromUrl(webView.getUrl());
        if (actual == null) actual = PasswordVault.originFromUrl(requestedOrigin);
        if (actual == null) return;

        List<PasswordEntry> list = PasswordVault.getInstance(activity).findByOrigin(actual);
        if (list.isEmpty()) {
            CatToast.show(activity, R.string.pw_not_found, 0);
            return;
        }
        if (list.size() == 1) {
            fill(webView, list.get(0));
            return;
        }

        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            String u = list.get(i).getUsername();
            labels[i] = (u == null || u.isEmpty()) ? activity.getString(R.string.pw_no_username) : u;
        }
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.pw_choose_title)
                .setItems(labels, (d, which) -> fill(webView, list.get(which)))
                .setNegativeButton(R.string.app_cancel, null)
                .create();
        dialog.show();
    }

    public static void fill(NinjaWebView webView, PasswordEntry entry) {
        if (webView == null || entry == null) return;
        try {
            String js = "window.__fossPm && window.__fossPm.fill("
                    + JSONObject.quote(entry.getUsername() == null ? "" : entry.getUsername()) + ","
                    + JSONObject.quote(entry.getPassword() == null ? "" : entry.getPassword()) + ");";
            webView.evaluateJavascript(js, null);
        } catch (Exception e) {
            Log.w(TAG, "Could not fill password", e);
        }
    }
}
