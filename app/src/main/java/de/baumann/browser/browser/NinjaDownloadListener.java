package de.baumann.browser.browser;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.WebView;
import android.widget.EditText;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONObject;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import de.baumann.browser.R;
import de.baumann.browser.unit.BrowserUnit;
import de.baumann.browser.unit.HelperUtils;
import de.baumann.browser.view.CatToast;
import de.baumann.browser.view.NinjaWebView;

public class NinjaDownloadListener implements DownloadListener {

    private static final String TAG = "FOSS Browser";
    private static final long BLOB_TOKEN_TTL_MS = 300_000L;
    private static final Map<String, Long> BLOB_TOKENS = new ConcurrentHashMap<>();
    private final WebView webView;

    public NinjaDownloadListener(WebView webView) {
        this.webView = webView;
    }

    @Override
    public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimeType, long contentLength) {
        Context context = webView.getContext();
        if (context instanceof Activity) {
            saveAs((Activity) context, webView, url, null, mimeType, contentDisposition, userAgent);
        } else {
            Log.e(TAG, "Context is not an Activity; cannot show saveAs dialog.");
        }
    }

    private static String registerBlobToken() {
        long now = System.currentTimeMillis();
        BLOB_TOKENS.entrySet().removeIf(e -> e.getValue() < now);
        String token = UUID.randomUUID().toString();
        BLOB_TOKENS.put(token, now + BLOB_TOKEN_TTL_MS);
        return token;
    }

    public static boolean consumeBlobToken(String token) {
        if (token == null) return false;
        Long expiresAt = BLOB_TOKENS.remove(token);
        return expiresAt != null && expiresAt >= System.currentTimeMillis();
    }

    public static String sanitizeFileName(String name) {
        if (name == null) return "download";
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (clean.endsWith(".")) {
            clean = clean.substring(0, clean.length() - 1).trim();
        }
        if (clean.isEmpty()) clean = "download";
        if (clean.length() > 150) clean = clean.substring(0, 150);
        return clean;
    }

    private static String extensionForMimeType(String mimeType) {
        if (mimeType == null || mimeType.isEmpty()) return "bin";
        String pureMime = mimeType;
        int semicolon = pureMime.indexOf(';');
        if (semicolon != -1) pureMime = pureMime.substring(0, semicolon);
        String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(pureMime.trim().toLowerCase(Locale.ROOT));
        if (ext != null && !ext.isEmpty()) return ext;
        if (pureMime.contains("pdf")) return "pdf";
        if (pureMime.contains("image/png")) return "png";
        if (pureMime.contains("image/jpeg")) return "jpg";
        return "bin";
    }

    private static String prepareInitialFilename(WebView webView, String url, String customName, String mimeType, String contentDisposition) {
        if (customName != null && !customName.isEmpty()) {
            return sanitizeFileName(customName);
        }

        String effectiveMime = mimeType;
        if ((effectiveMime == null || effectiveMime.isEmpty()) && url != null && url.startsWith("data:")) {
            effectiveMime = mimeFromDataUrl(url);
        }

        // Dateiname mit Zeitstempel für Blobs und Data-URIs generieren
        if (url != null && (url.startsWith("blob:") || url.startsWith("data:"))) {
            String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
            String domain = (webView != null) ? HelperUtils.domain(webView.getUrl()) : "download";
            if (domain.isEmpty()) domain = "download";
            String ext = extensionForMimeType(effectiveMime);
            return sanitizeFileName(domain) + "_" + timestamp + "." + ext;
        }

        // Standard-Erkennung für reguläre HTTP/HTTPS-Links (inkl. Content-Disposition)
        String guessed = URLUtil.guessFileName(url, contentDisposition, mimeType);
        if (guessed == null || guessed.isEmpty()) guessed = "download.bin";
        int queryIndex = guessed.indexOf("?");
        if (queryIndex != -1) guessed = guessed.substring(0, queryIndex);

        int hashIndex = guessed.indexOf("#");
        if (hashIndex != -1) guessed = guessed.substring(0, hashIndex);

        return sanitizeFileName(guessed);
    }

    private static String mimeFromDataUrl(String dataUrl) {
        if (dataUrl == null || !dataUrl.startsWith("data:")) return null;
        int comma = dataUrl.indexOf(',');
        if (comma <= 5) return null;
        String header = dataUrl.substring(5, comma);
        int semicolon = header.indexOf(';');
        if (semicolon != -1) header = header.substring(0, semicolon);
        header = header.trim();
        return header.isEmpty() ? null : header;
    }

    @SuppressLint("SetTextI18n")
    public static void saveAs(final Activity activity, final WebView webView, final String url, final String name, final String mimeType) {
        saveAs(activity, webView, url, name, mimeType, null,
                webView != null ? webView.getSettings().getUserAgentString() : null);
    }

    private static void saveAs(final Activity activity, final WebView webView, final String url,
                               final String name, final String mimeType,
                               final String contentDisposition, final String userAgent) {
        if (url == null) return;

        try {
            BrowserController browserController = NinjaWebView.getBrowserController();
            if (browserController == null) return;

            String filename = prepareInitialFilename(webView, url, name, mimeType, contentDisposition);
            String prefix = filename;
            String extension = ".bin";

            int dotIndex = filename.lastIndexOf(".");
            if (dotIndex > 0 && dotIndex < filename.length() - 1) {
                prefix = filename.substring(0, dotIndex);
                extension = filename.substring(dotIndex);
            }

            View dialogView = View.inflate(activity, R.layout.dialog_edit, null);
            EditText editTop = dialogView.findViewById(R.id.editTop);
            EditText editBottom = dialogView.findViewById(R.id.editBottom);

            ((TextInputLayout) dialogView.findViewById(R.id.editTopLayout)).setHint(activity.getString(R.string.dialog_title_hint));
            ((TextInputLayout) dialogView.findViewById(R.id.editBottomLayout)).setHint(activity.getString(R.string.dialog_extension_hint));

            editTop.setText(prefix);
            editBottom.setText(extension.length() <= 10 ? extension : ".bin");

            MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                    .setView(dialogView)
                    .setNegativeButton(activity.getString(R.string.app_cancel), (dialog, which) -> dialog.cancel())
                    .setPositiveButton(activity.getString(R.string.app_ok), null);

            AlertDialog dialog = builder.create();
            HelperUtils.setupCardView(activity, dialogView, filename, url, webView, activity.getString(R.string.menu_save_as), dialog, true);
            Objects.requireNonNull(dialog.getWindow()).setGravity(Gravity.BOTTOM);
            dialog.show();

            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String rawTitle = editTop.getText().toString().trim();
                String extInput = editBottom.getText().toString().trim();
                if (!extInput.isEmpty() && !extInput.startsWith(".")) {
                    extInput = "." + extInput;
                }
                extInput = extInput.replaceAll("[^A-Za-z0-9.+-]", "");

                if (rawTitle.isEmpty() || extInput.length() <= 1 || extInput.equals(".")) {
                    CatToast.show(activity, activity.getString(R.string.toast_input_empty), 3);
                    return;
                }
                if (extInput.length() > 10) {
                    extInput = ".bin";
                }

                String title = sanitizeFileName(rawTitle);
                String finalFileName = title + extInput;

                if (url.startsWith("blob:")) {
                    handleBlobDownload(activity, webView, url, mimeType, finalFileName);
                } else if (url.startsWith("data:")) {
                    String effectiveMime = (mimeType == null || mimeType.isEmpty())
                            ? mimeFromDataUrl(url) : mimeType;
                    saveBytesToMediaStore(activity, url, finalFileName, effectiveMime);
                } else {
                    enqueueSystemDownload(activity, webView, url, finalFileName, extInput, mimeType, userAgent);
                }
                dialog.dismiss();
            });

        } catch (Exception e) {
            Log.e(TAG, "SaveAs error: ", e);
        }
    }

    private static void handleBlobDownload(Activity activity, WebView webView, String url, String mimeType, String finalFileName) {
        if (webView == null) return;

        String token = registerBlobToken();
        String safeUrl = JSONObject.quote(url);
        String safeMime = JSONObject.quote(mimeType != null ? mimeType : "");
        String safeName = JSONObject.quote(finalFileName);
        String safeToken = JSONObject.quote(token);

        String jsCode = "(function() {" +
                "  try {" +
                "    if (!window.AndroidInterface) return 'NO_INTERFACE';" +
                "    fetch(" + safeUrl + ")" +
                "      .then(response => response.blob())" +
                "      .then(blob => {" +
                "        const reader = new FileReader();" +
                "        reader.onloadend = () => {" +
                "          window.AndroidInterface.processBlobSaveAs(reader.result, " + safeMime + ", " + safeName + ", " + safeToken + ");" +
                "        };" +
                "        reader.readAsDataURL(blob);" +
                "      })" +
                "      .catch(err => console.error('Blob fetch error:', err));" +
                "    return 'OK';" +
                "  } catch (err) {" +
                "    console.error('Blob script error:', err);" +
                "    return 'ERROR';" +
                "  }" +
                "})();";

        activity.runOnUiThread(() -> webView.evaluateJavascript(jsCode, result -> {
            // Zeigt die Snackbar nur, wenn JS blockiert ist (null) oder das Skript nicht starten konnte
            if (!"\"OK\"".equals(result)) {
                Snackbar snackbar = Snackbar.make(webView, R.string.hint_blob, Snackbar.LENGTH_SHORT);
                HelperUtils.makeSnackbarRound(snackbar);
                snackbar.setAction(activity.getString(R.string.app_ok), v -> {
                    if (webView.getUrl() != null) {
                        BrowserUnit.intentURL(activity, Uri.parse(webView.getUrl()));
                    }
                });
                snackbar.show();
            }
        }));
    }

    private static void enqueueSystemDownload(Activity activity, WebView webView, String url, String finalFileName,
                                              String extension, String mimeType, String userAgent) {
        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null && !cookie.isEmpty()) {
                request.addRequestHeader("Cookie", cookie);
            }
            if (userAgent != null && !userAgent.isEmpty()) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            if (webView != null && webView.getUrl() != null && webView.getUrl().startsWith("http")) {
                request.addRequestHeader("Referer", webView.getUrl());
            }
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setTitle(finalFileName);

            String cleanExt = extension.length() > 1 ? extension.substring(1).toLowerCase(Locale.ROOT) : "";
            String resolvedMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(cleanExt);
            if (resolvedMime == null && mimeType != null && !mimeType.isEmpty()) {
                resolvedMime = mimeType;
            }
            if (resolvedMime != null) {
                request.setMimeType(resolvedMime);
            }

            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, finalFileName);

            DownloadManager manager = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (manager != null) {
                long id = manager.enqueue(request);
                if (id == -1) {
                    CatToast.show(activity, activity.getString(R.string.app_error), 2);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "DownloadManager error: ", e);
            CatToast.show(activity, activity.getString(R.string.app_error) + ": " + e.getLocalizedMessage(), 2);
        }
    }

    public static void saveBytesToMediaStore(Context context, String dataUrl, String savedFileName, String mimeType) {
        new Thread(() -> {
            ContentResolver resolver = context.getContentResolver();
            Uri uri = null;
            try {
                byte[] decodedBytes = new DataURIParser(dataUrl).getImageData();
                if (decodedBytes == null || decodedBytes.length == 0) {
                    throw new IllegalArgumentException("Empty download data");
                }

                String fileName = sanitizeFileName(savedFileName);
                String effectiveMime = (mimeType == null || mimeType.isEmpty())
                        ? mimeFromDataUrl(dataUrl) : mimeType;
                if (effectiveMime == null || effectiveMime.isEmpty()) {
                    effectiveMime = "application/octet-stream";
                }

                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                values.put(MediaStore.MediaColumns.MIME_TYPE, effectiveMime);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                }

                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    throw new IllegalStateException("MediaStore insert failed");
                }
                try (OutputStream os = resolver.openOutputStream(uri)) {
                    if (os == null) {
                        throw new IllegalStateException("Cannot open output stream");
                    }
                    os.write(decodedBytes);
                    os.flush();
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    resolver.update(uri, done, null, null);
                }

                // Garantiert die Ausführung auf dem UI-Thread
                new Handler(Looper.getMainLooper()).post(() -> {
                    String text = context.getString(R.string.app_done) + ". " + context.getString(R.string.menu_download) + "?";
                    CatToast.show(context, text, 1);
                });
            } catch (Exception e) {
                Log.e(TAG, "MediaStore write error: ", e);
                if (uri != null) {
                    try {
                        resolver.delete(uri, null, null);
                    } catch (Exception ignored) {}
                }
                new Handler(Looper.getMainLooper()).post(() ->
                        CatToast.show(context, context.getString(R.string.app_error) + ": " + e.getLocalizedMessage(), 2)
                );
            }
        }).start();
    }

    public static class DataURIParser {
        private final byte[] imageData;

        public DataURIParser(String url) {
            if (url == null || !url.startsWith("data:")) {
                this.imageData = new byte[0];
                return;
            }

            int commaIndex = url.indexOf(",");
            String data = (commaIndex != -1) ? url.substring(commaIndex + 1) : "";

            byte[] decoded;
            try {
                if (url.toLowerCase(Locale.ROOT).contains(";base64")) {
                    decoded = Base64.decode(data, Base64.DEFAULT);
                } else {
                    decoded = Uri.decode(data).getBytes(StandardCharsets.UTF_8);
                }
            } catch (Exception e) {
                decoded = new byte[0];
            }
            this.imageData = decoded;
        }

        public byte[] getImageData() {
            return imageData;
        }
    }
}