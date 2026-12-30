package de.baumann.browser.view;

import static android.content.ContentValues.TAG;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebBackForwardList;
import android.webkit.WebHistoryItem;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.preference.PreferenceManager;
import androidx.webkit.ScriptHandler;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import de.baumann.browser.R;
import de.baumann.browser.activity.BrowserActivity;
import de.baumann.browser.browser.AlbumController;
import de.baumann.browser.browser.BrowserController;
import de.baumann.browser.browser.ProfileConfig;
import de.baumann.browser.browser.NinjaDownloadListener;
import de.baumann.browser.browser.NinjaWebChromeClient;
import de.baumann.browser.browser.NinjaWebViewClient;
import de.baumann.browser.browser.WebAppInterface;
import de.baumann.browser.database.FaviconHelper;
import de.baumann.browser.database.Record;
import de.baumann.browser.database.RecordAction;
import de.baumann.browser.password.PasswordManager;
import de.baumann.browser.unit.BrowserUnit;
import de.baumann.browser.unit.HelperUtils;
import de.baumann.browser.unit.TrackingUtils;

public class NinjaWebView extends WebView implements AlbumController {


    /**
     * Desktop browsers ignore <meta name="viewport">. Removing it in desktop mode
     * lets WebView use its wide layout viewport instead of the mobile device-width
     * layout, so responsive pages render in desktop layout as well.
     */
    public static final String DESKTOP_VIEWPORT_JS =
            "(function(){" +
            "function fix(){" +
            "try{" +
            "var ms=document.querySelectorAll('meta[name=\"viewport\"]');" +
            "for(var i=ms.length-1;i>=0;i--){if(ms[i].parentNode){ms[i].parentNode.removeChild(ms[i]);}}" +
            "}catch(e){}" +
            "}" +
            "fix();" +
            "if(!window.__fossDesktopViewportFix){" +
            "window.__fossDesktopViewportFix=true;" +
            "try{" +
            "var ob=new MutationObserver(fix);" +
            "ob.observe(document.documentElement||document,{childList:true,subtree:true});" +
            "setTimeout(function(){try{ob.disconnect();}catch(e){}},5000);" +
            "}catch(e){}" +
            "document.addEventListener('DOMContentLoaded',fix);" +
            "window.addEventListener('load',fix);" +
            "}" +
            "})();";

    public void setReaderMode() {}
    private String profile;
    private ScriptHandler desktopViewportHandler;
    private SharedPreferences sp;
    private static BrowserController browserController;

    private Context context;
    private NinjaWebViewClient webViewClient;
    private NinjaWebChromeClient webChromeClient;
    private NinjaDownloadListener downloadListener;
    private AdapterTabs adapterTabRecycling;
    private AlbumController predecessor;

    private Bitmap favicon;
    private String currentAlbumTitle = "";
    private String currentAlbumUrl = "";
    private boolean foreground;
    private boolean isDocumentStartScriptAdded;

    public boolean fingerPrintProtection;
    public boolean history;
    public boolean adBlock;
    public boolean javaScript;
    public boolean saveData;
    public boolean camera;
    public boolean micro;
    public boolean location;
    private boolean isProtectionSetup;

    private boolean isFastScrollDragging;
    private int cachedMaxOffset;

    public NinjaWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public NinjaWebView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public NinjaWebView(Context context) {
        super(context);
        sp = PreferenceManager.getDefaultSharedPreferences(context);
        String currentProfile = ProfileConfig.PROFILE_STANDARD;
        this.context = context;
        this.foreground = false;
        this.fingerPrintProtection = ProfileConfig.getBoolean(sp, currentProfile, "_fingerPrintProtection");
        this.history = ProfileConfig.getBoolean(sp, currentProfile, "_saveHistory");
        this.adBlock = ProfileConfig.getBoolean(sp, currentProfile, "_adBlock");
        this.javaScript = ProfileConfig.getBoolean(sp, currentProfile, "_javascript");
        this.saveData = ProfileConfig.getBoolean(sp, currentProfile, "_saveData");
        this.camera = ProfileConfig.getBoolean(sp, currentProfile, "_camera");
        this.micro = ProfileConfig.getBoolean(sp, currentProfile, "_microphone");
        this.location = ProfileConfig.getBoolean(sp, currentProfile, "_location");

        this.webViewClient = new NinjaWebViewClient(this);
        this.webChromeClient = new NinjaWebChromeClient(this);
        this.downloadListener = new NinjaDownloadListener(this);

        initWebView();
    }

    private synchronized void initWebView() {
        setWebViewClient(webViewClient);
        setWebChromeClient(webChromeClient);
        setDownloadListener(downloadListener);
        PasswordManager.attach(this);
    }


    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    public synchronized void initPreferences(String url) {

        setRendererPriorityPolicy(RENDERER_PRIORITY_IMPORTANT, true);
        // Der DRM-Workaround wird einmalig eingerichtet und bleibt immer aktiv
        if (!isProtectionSetup) {
            TrackingUtils.DrmWorkaround.setup(this);
            isProtectionSetup = true;
        }

        WebSettings webSettings = getSettings();
        webSettings.setDefaultTextEncodingName("utf-8");
        webSettings.setSafeBrowsingEnabled(false);
        webSettings.setSupportZoom(true);
        webSettings.setBuiltInZoomControls(true);
        webSettings.setDisplayZoomControls(false);
        webSettings.setSupportMultipleWindows(true);
        webSettings.setAllowFileAccess(true);
        webSettings.setTextZoom(Integer.parseInt(Objects.requireNonNull(sp.getString("sp_fontSize", "100"))));
        webSettings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        initScrollbars();

        profile = ProfileConfig.profileForUrl(context, url);

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webSettings, ProfileConfig.getBoolean(sp, profile, "_night"));
        }

        configureUserAgentAndViewport(webSettings);

        webSettings.setDomStorageEnabled(ProfileConfig.getBoolean(sp, profile, "_dom"));
        webSettings.setMediaPlaybackRequiresUserGesture(ProfileConfig.getBoolean(sp, profile, "_saveData"));
        webSettings.setBlockNetworkImage(!ProfileConfig.getBoolean(sp, profile, "_images"));
        webSettings.setGeolocationEnabled(ProfileConfig.getBoolean(sp, profile, "_location"));
        webSettings.setJavaScriptEnabled(ProfileConfig.getBoolean(sp, profile, "_javascript"));
        webSettings.setJavaScriptCanOpenWindowsAutomatically(ProfileConfig.getBoolean(sp, profile, "_javascriptPopUp"));

        fingerPrintProtection = ProfileConfig.getBoolean(sp, profile, "_fingerPrintProtection");
        history = ProfileConfig.getBoolean(sp, profile, "_saveHistory");
        adBlock = ProfileConfig.getBoolean(sp, profile, "_adBlock");
        javaScript = ProfileConfig.getBoolean(sp, profile, "_javascript");
        saveData = ProfileConfig.getBoolean(sp, profile, "_saveData");
        camera = ProfileConfig.getBoolean(sp, profile, "_camera");
        micro = ProfileConfig.getBoolean(sp, profile, "_microphone");
        location = ProfileConfig.getBoolean(sp, profile, "_location");

        // Must run after the effective profile's fingerprint flag has been resolved.
        TrackingUtils.FingerprintProtector.updateWebViewProtection(this, fingerPrintProtection);

        try {
            CookieManager manager = CookieManager.getInstance();
            manager.setAcceptCookie(ProfileConfig.getBoolean(sp, profile, "_cookies"));
            manager.setAcceptThirdPartyCookies(this, ProfileConfig.getBoolean(sp, profile, "_cookiesThirdParty"));
        } catch (Exception e) {
            Log.i(TAG, "Error loading cookies: " + e);
        }

        this.addJavascriptInterface(new WebAppInterface(context), "AndroidInterface");
    }


    private void initScrollbars() {
        setVerticalScrollBarEnabled(true);
        setHorizontalScrollBarEnabled(true);
        setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        setScrollbarFadingEnabled(true);
        setScrollBarFadeDuration(300);

        float density = getResources().getDisplayMetrics().density;
        setScrollBarSize((int) (8 * density)); // 5dp Balken + 3dp Abstand = 8dp

        Drawable vThumb = ContextCompat.getDrawable(getContext(), R.drawable.bg_fastscroll_thumb);
        Drawable hThumb = ContextCompat.getDrawable(getContext(), R.drawable.bg_fastscroll_thumb);
        setVerticalScrollbarThumbDrawable(vThumb);
        setHorizontalScrollbarThumbDrawable(hThumb);
    }

    private void configureUserAgentAndViewport(WebSettings webSettings) {
        String defaultAgent = WebSettings.getDefaultUserAgent(context);

        // Echte Major-Version aus dem System-WebView auslesen (z.B. "142"), Fallback auf "140"
        String chromeMajor = "140";
        Matcher matcher = Pattern.compile("Chrome/(\\d+)").matcher(defaultAgent);
        if (matcher.find()) {
            chromeMajor = matcher.group(1);
        }

        // Vereinheitlichter Standard-UA mit aktueller Major-Version (ohne Gerätemodell & ohne "; wv")
        String mobileUserAgent = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + chromeMajor + ".0.0.0 Mobile Safari/537.36";
        String desktopUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + chromeMajor + ".0.0.0 Safari/537.36";

        String ownUserAgentMobile = sp.getString("sp_userAgent", "").trim();
        String ownUserAgentDesktop = sp.getString("sp_userAgent_desktop", "").trim();

        if (sp.getBoolean("userAgentSwitch", false) && !ownUserAgentMobile.isEmpty()) {
            mobileUserAgent = ownUserAgentMobile;
        }
        if (sp.getBoolean("userAgentSwitch_desktop", false) && !ownUserAgentDesktop.isEmpty()) {
            desktopUserAgent = ownUserAgentDesktop;
        }

        boolean desktop = ProfileConfig.getBoolean(sp, profile, "_desktop");
        configureDesktopViewportScript(desktop);

        if (desktop) {
            webSettings.setUserAgentString(desktopUserAgent);
            webSettings.setUseWideViewPort(true);
            webSettings.setLoadWithOverviewMode(true);
            // Let loadWithOverviewMode fit the wide desktop layout into the screen.
            // setInitialScale(100) forced a 1:1 mobile-sized visual viewport.
            this.setInitialScale(0);
        } else {
            webSettings.setUserAgentString(mobileUserAgent);
            webSettings.setUseWideViewPort(false);
            webSettings.setLoadWithOverviewMode(false);
            this.setInitialScale(0);
        }
    }

    private void configureDesktopViewportScript(boolean desktop) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        if (desktop) {
            if (desktopViewportHandler == null) {
                desktopViewportHandler = WebViewCompat.addDocumentStartJavaScript(
                        this, DESKTOP_VIEWPORT_JS, Collections.singleton("*"));
            }
        } else if (desktopViewportHandler != null) {
            desktopViewportHandler.remove();
            desktopViewportHandler = null;
        }
    }

    public void setProfileDefaultValues() {
        RecordAction action = new RecordAction(context);
        action.open(true);
        // No default wiki bookmark
        action.close();

        sp.edit()
                .putBoolean("profileStandard_saveData", true)
                .putBoolean("profileStandard_images", true)
                .putBoolean("profileStandard_adBlock", true)
                .putBoolean("profileStandard_tracking", false)
                .putBoolean("profileStandard_location", false)
                .putBoolean("profileStandard_fingerPrintProtection", false)
                .putBoolean("profileStandard_cookies", true)
                .putBoolean("profileStandard_cookiesThirdParty", false)
                .putBoolean("profileStandard_deny_cookie_banners", true)
                .putBoolean("profileStandard_javascript", true)
                .putBoolean("profileStandard_javascriptPopUp", false)
                .putBoolean("profileStandard_saveHistory", true)
                .putBoolean("profileStandard_camera", false)
                .putBoolean("profileStandard_microphone", false)
                .putBoolean("profileStandard_dom", true)
                .putBoolean("profileStandard_night", true)
                .putBoolean("profileStandard_desktop", false)
                .putBoolean("profileStandard_readerUI", false)
                .putBoolean("profileStandard_drm", true)
                .apply();
    }

    public synchronized HashMap<String, String> getRequestHeaders(String url) {

        HashMap<String, String> requestHeaders = new HashMap<>();
        requestHeaders.put("Sec-GPC", "1");
        requestHeaders.put("X-Requested-With", "");

        if (ProfileConfig.getBoolean(context, url, "_saveData")) {
            requestHeaders.put("Save-Data", "on");
        }

        return requestHeaders;
    }

    @Override
    public synchronized void stopLoading() {
        super.stopLoading();
    }

    @Override
    public synchronized void reload() {

        this.setReaderMode();
        String currentUrl = this.getUrl();
        this.initPreferences(currentUrl);
        super.reload();
    }

    @Override
    public synchronized void goBack() {
        prepareHistoryNavigation(-1);
        super.goBack();
    }

    @Override
    public synchronized void goForward() {
        prepareHistoryNavigation(1);
        super.goForward();
    }

    private void prepareHistoryNavigation(int step) {
        WebBackForwardList backForwardList = this.copyBackForwardList();
        int targetIndex = backForwardList.getCurrentIndex() + step;

        if (targetIndex >= 0 && targetIndex < backForwardList.getSize()) {
            WebHistoryItem historyItem = backForwardList.getItemAtIndex(targetIndex);
            if (historyItem != null) {
                String targetUrl = historyItem.getUrl();
                String currentUrl = this.getUrl();

                // 1. Bei Domainwechsel zuerst auf Standard-Profil zurücksetzen
                if (currentUrl != null
                        && !Objects.equals(HelperUtils.domain(currentUrl), HelperUtils.domain(targetUrl))) {
                    sp.edit().putString("profile", "profileStandard").apply();
                }

                // 2. WebView-Einstellungen für das ermittelte Profil anwenden
                initPreferences(targetUrl);
            }
        }
    }

    @Override
    public synchronized void loadUrl(@NonNull String url) {

        this.setReaderMode();

        InputMethodManager imm = (InputMethodManager) this.context.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(this.getWindowToken(), 0);
        }

        String urlToLoad = BrowserUnit.redirectURL(this, sp, url);

        if (!Objects.equals(HelperUtils.domain(this.getUrl()), HelperUtils.domain(urlToLoad))) {
            sp.edit().putString("profile", "profileStandard").apply();
        }

        favicon = null;

        profile = ProfileConfig.profileForUrl(context, urlToLoad);

        // 1. Erst HTTP-Warnung prüfen (auf der finalen urlToLoad, falls redirectURL schon auf https gehoben hat)
        if (urlToLoad.startsWith("http://") && sp.getBoolean("http_dialog", true)) {
            initPreferences(BrowserUnit.queryWrapper(context, urlToLoad));
            showHttpWarningDialog(urlToLoad);
            return;
        }

        // 2. Dann Tracking-Parameter bereinigen (inkl. Snackbar mit Undo)
        urlToLoad = TrackingUtils.cleanIfEnabled(this, urlToLoad);

        // 3. Seite einmalig sauber initialisieren und laden
        String wrappedUrl = BrowserUnit.queryWrapper(context, urlToLoad);
        initPreferences(wrappedUrl);

        // 4. Android 17+ (API 37): Berechtigung für lokales Netzwerk prüfen
        if (BrowserActivity.isLocalNetworkUrl(wrappedUrl) && context instanceof BrowserActivity) {
            ((BrowserActivity) context).requestLocalNetworkPermission(isGranted -> {
                if (isGranted) {
                    super.loadUrl(wrappedUrl, getRequestHeaders(wrappedUrl));
                }
            });
            return;
        }

        super.loadUrl(wrappedUrl, getRequestHeaders(wrappedUrl));
    }

    private void showHttpWarningDialog(String url) {
        stopLoading();
        String message = context.getString(R.string.toast_unsecured);

        View dialogView = View.inflate(context, R.layout.dialog_menu, null);
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(context);
        builder.setPositiveButton(context.getString(R.string.app_cancel), (dialog, which) -> {
            dialog.cancel();
            loadUrl("about:blank");
        });
        builder.setView(dialogView);

        TextView overflowMessage = dialogView.findViewById(R.id.overflowMessage);
        overflowMessage.setText(message);
        overflowMessage.setVisibility(View.VISIBLE);

        String secure = url.replace("http://", "https://");

        AlertDialog dialog = builder.create();
        HelperUtils.setupCardView(HelperUtils.getActivity(context), dialogView, HelperUtils.domain(url), url, this, message, dialog, true);
        Objects.requireNonNull(dialog.getWindow()).setGravity(Gravity.BOTTOM);
        dialog.setCancelable(false);
        dialog.show();

        List<MenuItem> gridList = new LinkedList<>();
        gridList.add(new MenuItem("https://", R.drawable.icon_secure));
        gridList.add(new MenuItem("http://", R.drawable.icon_unsecure));
        gridList.add(new MenuItem(context.getString(R.string.app_never), R.drawable.icon_close));

        AdapterMenu gridAdapter = new AdapterMenu(context, gridList, (item, position) -> {
            dialog.cancel();
            String target;
            switch (position) {
                case 0:
                    target = BrowserUnit.queryWrapper(context, secure);
                    initPreferences(target);
                    super.loadUrl(target, getRequestHeaders(target));
                    break;
                case 1:
                    target = BrowserUnit.queryWrapper(context, url);
                    initPreferences(target);
                    super.loadUrl(target, getRequestHeaders(target));
                    break;
                case 2:
                    sp.edit().putBoolean("http_dialog", false).apply();
                    target = BrowserUnit.queryWrapper(context, url);
                    initPreferences(target);
                    super.loadUrl(target, getRequestHeaders(target));
                    break;
            }
        });

        HelperUtils.setupRecylerView(context, dialogView, gridAdapter);
    }

    @SuppressLint("SetJavaScriptEnabled")
    public void applyCustomSelectionStyle() {

        int bgColor = HelperUtils.AppColors.colorSecondaryContainer;
        int r = Color.red(bgColor);
        int g = Color.green(bgColor);
        int b = Color.blue(bgColor);

        String selectionRgba = String.format(Locale.US, "rgba(%d, %d, %d, 0.45)", r, g, b);
        String tapRgba = String.format(Locale.US, "rgba(%d, %d, %d, 0.30)", r, g, b);

        String css = "::selection { background-color: " + selectionRgba + " !important; color: inherit !important; } " +
                "* { -webkit-tap-highlight-color: " + tapRgba + " !important; outline-color: " + tapRgba + " !important; }";

        String js = "(function() {" +
                "  var inject = function() {" +
                "    var target = document.head || document.documentElement;" +
                "    if (!target) return;" +
                "    var style = document.getElementById('custom-selection-style');" +
                "    if (!style) {" +
                "      style = document.createElement('style');" +
                "      style.id = 'custom-selection-style';" +
                "    }" +
                "    style.textContent = '" + css + "';" +
                "    target.appendChild(style);" +
                "  };" +
                "  if (document.readyState === 'loading') {" +
                "    document.addEventListener('DOMContentLoaded', inject);" +
                "  } else {" +
                "    inject();" +
                "  }" +
                "})();";

        WebSettings settings = getSettings();
        if (settings.getJavaScriptEnabled()) {
            if (!isDocumentStartScriptAdded && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(this, js, Collections.singleton("*"));
                isDocumentStartScriptAdded = true;
            }
            evaluateJavascript(js, null);
        } else {
            settings.setJavaScriptEnabled(true);
            evaluateJavascript(js, value -> settings.setJavaScriptEnabled(false));
        }
    }
    private float dragStartY;
    private int dragStartScrollY;
    private long lastScrollTime;

    @Override
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        lastScrollTime = SystemClock.uptimeMillis();
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float density = getResources().getDisplayMetrics().density;
        float touchWidth = 28 * density;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // 1. Prüfen: Ist der Scrollbalken aktuell überhaupt sichtbar? (z.B. 1,5 Sek. nach Scrollen)
                boolean isScrollbarVisible = (SystemClock.uptimeMillis() - lastScrollTime) < 1500;

                if (isScrollbarVisible && event.getX() >= getWidth() - touchWidth) {
                    int range = computeVerticalScrollRange();
                    int extent = computeVerticalScrollExtent();
                    int maxOffset = range - extent;

                    if (maxOffset > 0) {
                        int offset = computeVerticalScrollOffset();
                        float thumbHeight = Math.max(48 * density, ((float) extent / range) * getHeight());
                        float scrollableTrack = Math.max(1f, getHeight() - thumbHeight);
                        float thumbTop = ((float) offset / maxOffset) * scrollableTrack;
                        float thumbBottom = thumbTop + thumbHeight;
                        float hitPadding = 16 * density;

                        cachedMaxOffset = maxOffset;
                        isFastScrollDragging = true;

                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                        if (getVerticalScrollbarThumbDrawable() != null) {
                            getVerticalScrollbarThumbDrawable().setTint(HelperUtils.AppColors.colorSecondary);
                        }

                        // Fall A: Finger trifft den Balken -> Sanftes relatives Ziehen ohne Sprung
                        if (event.getY() >= thumbTop - hitPadding && event.getY() <= thumbBottom + hitPadding) {
                            dragStartY = event.getY();
                            dragStartScrollY = offset;
                        }
                        // Fall B: Finger tippt auf die Schiene (z.B. unten) -> Sofort dorthin springen!
                        else {
                            float targetThumbTop = Math.max(0f, Math.min(scrollableTrack, event.getY() - (thumbHeight / 2f)));
                            int targetY = (int) ((targetThumbTop / scrollableTrack) * maxOffset);
                            scrollTo(getScrollX(), targetY);

                            // Danach nahtloses Weiterziehen ermöglichen
                            dragStartY = event.getY();
                            dragStartScrollY = targetY;
                        }
                        return true;
                    }
                }
                break;

            case MotionEvent.ACTION_MOVE:
                if (isFastScrollDragging && cachedMaxOffset > 0) {
                    lastScrollTime = SystemClock.uptimeMillis(); // Balken während des Ziehens wachhalten
                    float deltaY = event.getY() - dragStartY;
                    float thumbHeight = Math.max(48 * density, ((float) computeVerticalScrollExtent() / computeVerticalScrollRange()) * getHeight());
                    float scrollableTrack = Math.max(1f, getHeight() - thumbHeight);

                    int targetY = dragStartScrollY + (int) ((deltaY / scrollableTrack) * cachedMaxOffset);
                    targetY = Math.max(0, Math.min(cachedMaxOffset, targetY));

                    if (targetY != getScrollY()) {
                        scrollTo(getScrollX(), targetY);
                    }
                    return true;
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (isFastScrollDragging) {
                    isFastScrollDragging = false;
                    lastScrollTime = SystemClock.uptimeMillis(); // Fade-out-Timer neu starten
                    if (getVerticalScrollbarThumbDrawable() != null) {
                        getVerticalScrollbarThumbDrawable().setTintList(null);
                    }
                    return true;
                }
                break;
        }
        return super.onTouchEvent(event);
    }


    @Override
    public synchronized void activate() {
        requestFocus();
        foreground = true;
        if (adapterTabRecycling != null) {
            adapterTabRecycling.setActiveAlbum(this);
        }
    }

    @Override
    public synchronized void deactivate() {
        clearFocus();
        foreground = false;
    }

    @Override
    public synchronized void destroy() {
        stopLoading();
        PasswordManager.detach(this);
        onPause();
        clearHistory();
        setVisibility(GONE);
        removeAllViews();
        super.destroy();
    }

    @Override
    public String getAlbumTitle() {
        if (currentAlbumTitle != null && !currentAlbumTitle.isEmpty()) {
            return currentAlbumTitle;
        }
        return getTitle() != null ? getTitle() : "";
    }

    @Override
    public String getAlbumUrl() {
        if (currentAlbumUrl != null && !currentAlbumUrl.isEmpty()) {
            return currentAlbumUrl;
        }
        return getUrl() != null ? getUrl() : "";
    }

    public void setAlbumTitle(String title, String url) {
        updateRecyclingMeta(title, url);
    }

    public synchronized void updateTitle(int progress) {
        if (foreground) {
            browserController.updateProgress(progress);
        }
    }

    public synchronized void updateTitle(String title, String url) {
        updateRecyclingMeta(title, url);
    }

    private void updateRecyclingMeta(String title, String url) {
        this.currentAlbumTitle = title;
        this.currentAlbumUrl = url;
        if (adapterTabRecycling != null) {
            adapterTabRecycling.updateAlbumMeta(this);
        }
        if (foreground && browserController != null) {
            browserController.updateOmniBox();
        }
    }

    @Override
    public Bitmap getFavicon() {
        return favicon;
    }

    public void setFavicon(Bitmap favicon) {
        this.favicon = favicon;
        if (favicon != null && getUrl() != null) {
            try (FaviconHelper faviconHelper = new FaviconHelper(context)) {
                faviconHelper.addFavicon(this.context, getUrl(), favicon);
            }
        }
        if (adapterTabRecycling != null) {
            adapterTabRecycling.updateAlbumFavicon(this);
        }
        if (foreground && browserController != null) {
            browserController.updateOmniBox();
        }
    }

    public void resetFavicon() {
        this.favicon = null;
        if (adapterTabRecycling != null) {
            adapterTabRecycling.updateAlbumFavicon(this);
        }
        if (foreground && browserController != null) {
            browserController.updateOmniBox();
        }
    }

    public boolean isForeground() {
        return foreground;
    }

    public boolean isFingerPrintProtection() {
        return fingerPrintProtection;
    }

    public boolean isHistory() {
        return history;
    }

    public boolean isAdBlock() {
        return adBlock;
    }

    private boolean skipTrackingOnce;

    public void loadUrlWithoutTrackingFilter(@NonNull String url) {
        this.skipTrackingOnce = true;
        loadUrl(url);
    }

    public boolean consumeSkipTrackingOnce() {
        if (skipTrackingOnce) {
            skipTrackingOnce = false;
            return true;
        }
        return false;
    }


    public boolean isSaveData() {
        return saveData;
    }

    public static BrowserController getBrowserController() {
        return browserController;
    }

    public void setBrowserController(BrowserController browserController) {
        NinjaWebView.browserController = browserController;
    }

    public void setAdapterTabRecycling(AdapterTabs adapterTabRecycling) {
        this.adapterTabRecycling = adapterTabRecycling;
    }
    public AlbumController getPredecessor() {
        return predecessor;
    }

    public void setPredecessor(AlbumController predecessor) {
        this.predecessor = predecessor;
    }

}
