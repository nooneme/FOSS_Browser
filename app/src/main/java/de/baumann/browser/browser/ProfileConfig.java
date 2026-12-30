package de.baumann.browser.browser;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import de.baumann.browser.unit.HelperUtils;

/**
 * Single source of truth for per-site profile switches: list of suffixes,
 * canonical default values (matching preference_profile_standard.xml) and
 * effective-profile resolution (domain when the site is saved, Standard otherwise).
 */
public final class ProfileConfig {

    public static final String PROFILE_STANDARD = "profileStandard";

    public static final String[] SUFFIXES = {
            "_saveData", "_images", "_adBlock", "_tracking", "_location",
            "_fingerPrintProtection", "_cookies", "_cookiesThirdParty",
            "_deny_cookie_banners", "_javascript", "_javascriptPopUp",
            "_saveHistory", "_camera", "_microphone", "_dom", "_night",
            "_drm", "_desktop", "_readerUI"
    };

    private static final Map<String, Boolean> DEFAULTS;

    static {
        Map<String, Boolean> m = new LinkedHashMap<>();
        m.put("_saveData", true);
        m.put("_images", true);
        m.put("_adBlock", true);
        m.put("_tracking", false);
        m.put("_location", false);
        m.put("_fingerPrintProtection", false);
        m.put("_cookies", true);
        m.put("_cookiesThirdParty", false);
        m.put("_deny_cookie_banners", true);
        m.put("_javascript", true);
        m.put("_javascriptPopUp", false);
        m.put("_saveHistory", true);
        m.put("_camera", false);
        m.put("_microphone", false);
        m.put("_dom", true);
        m.put("_night", true);
        m.put("_drm", true);
        m.put("_desktop", false);
        m.put("_readerUI", false);
        DEFAULTS = Collections.unmodifiableMap(m);
    }

    private ProfileConfig() {}

    public static boolean defaultValue(String suffix) {
        Boolean value = DEFAULTS.get(suffix);
        return value != null && value;
    }

    /**
     * Canonical website key: strips www./m./mobile./wap. prefixes so that the
     * desktop/mobile variants of one site share the same profile.
     */
    public static String siteKey(String urlOrDomain) {
        String domain = HelperUtils.domain(urlOrDomain);
        if (domain.isEmpty()) return "";
        domain = domain.toLowerCase(java.util.Locale.ROOT);
        boolean changed = true;
        while (changed) {
            changed = false;
            String[] prefixes = {"www.", "mobile.", "wap.", "m."};
            for (String prefix : prefixes) {
                if (domain.startsWith(prefix)) {
                    String rest = domain.substring(prefix.length());
                    // Only strip when the rest is still a real domain (protects e.g. mobile.de).
                    if (rest.contains(".")) {
                        domain = rest;
                        changed = true;
                        break;
                    }
                }
            }
        }
        return domain;
    }

    /**
     * Saved sites use their stored profile key; every other site uses Standard.
     */
    public static String profileForUrl(Context context, String url) {
        if (context == null || url == null) return PROFILE_STANDARD;
        if (url.startsWith("about:") || url.startsWith("file:")) return PROFILE_STANDARD;
        try {
            ProfileList list = new ProfileList(context);
            String saved = list.findDomain(url);
            if (saved != null) return saved;
        } catch (Exception ignored) {}
        return PROFILE_STANDARD;
    }

    public static boolean getBoolean(SharedPreferences sp, String profile, String suffix) {
        return sp.getBoolean(profile + suffix, defaultValue(suffix));
    }

    public static boolean getBoolean(Context context, String url, String suffix) {
        SharedPreferences sp = PreferenceManager.getDefaultSharedPreferences(context);
        String profile = profileForUrl(context, url);
        return getBoolean(sp, profile, suffix);
    }
}
