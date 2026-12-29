package de.baumann.browser.password;

import android.util.Log;
import android.webkit.JavascriptInterface;

import de.baumann.browser.view.NinjaWebView;

/**
 * JavaScript bridge injected into pages by {@link PasswordManager}.
 *
 * <p>Only two operations are exposed: reporting a login form submission
 * (so the browser can offer to save it) and asking the browser to fill a
 * saved password. Retrieving stored credentials is intentionally not
 * possible from page JavaScript - the user picks the account through a
 * native dialog and the fill script is executed from the native side.</p>
 */
public class PasswordBridge {

    private static final String TAG = "PasswordBridge";
    private final NinjaWebView webView;
    private volatile String pageOrigin;

    PasswordBridge(NinjaWebView webView) {
        this.webView = webView;
    }

    void setPageOrigin(String origin) {
        this.pageOrigin = origin;
    }

    String getPageOrigin() {
        return pageOrigin;
    }

    @JavascriptInterface
    public void saveCandidate(String origin, String username, String password, String pageUrl) {
        try {
            // Capture the origin of the page that is actually loaded before posting,
            // so a page cannot submit credentials on behalf of another site.
            final String expectedOrigin = pageOrigin;
            webView.post(() -> PasswordManager.handleSaveCandidate(
                    webView, origin, username, password, pageUrl, expectedOrigin));
        } catch (Exception e) {
            Log.w(TAG, "saveCandidate failed", e);
        }
    }

    @JavascriptInterface
    public void requestAutofill(String origin) {
        try {
            webView.post(() -> PasswordManager.requestAutofill(webView, origin));
        } catch (Exception e) {
            Log.w(TAG, "requestAutofill failed", e);
        }
    }
}
