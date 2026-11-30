package com.zeyadmousa.roo7player;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;

public class MainActivity extends Activity {
    private static final String TAG = "Roo7Player";
    private static final int PERM_REQUEST = 71001;
    private static final int FILE_REQUEST = 71002;
    private static final int COVER_REQUEST = 71003;

    private WebView webView;
    private Roo7Bridge bridge;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean pickingBackdrop = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(5, 5, 7));
        webView.setOverScrollMode(android.view.View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(webView);

        // Edge-to-edge: fill the display cutout / punch-hole and let the CSS
        // safe-area insets pad the actual content.
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);

        bridge = new Roo7Bridge(this, webView);
        webView.addJavascriptInterface(bridge, "Roo7Android");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url.startsWith("file:///android_asset/")) return false;
                if (url.startsWith("content:") || url.startsWith("file:")) return false;
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> cb, FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                try {
                    Intent intent = params.createIntent();
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivityForResult(Intent.createChooser(intent, "Choose cover image"), FILE_REQUEST);
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "Could not open file picker", Toast.LENGTH_SHORT).show();
                }
                return true;
            }

            @Override public boolean onConsoleMessage(ConsoleMessage cm) {
                Log.d(TAG, cm.message() + " @ " + cm.sourceId() + ":" + cm.lineNumber());
                return true;
            }

            @Override public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                result.confirm();
                return true;
            }
        });

        webView.loadUrl("file:///android_asset/public/index.html");

        if (!hasAudioPermission() || !hasNotificationPermission()) requestAudioPermission();
        handleIncomingIntent(getIntent());
    }

    boolean hasAudioPermission() {
        String permission = Build.VERSION.SDK_INT >= 33
            ? Manifest.permission.READ_MEDIA_AUDIO
            : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    boolean hasNotificationPermission() {
        return Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    /** Ask for library access and, on Android 13+, notifications in one dialog. */
    void requestAudioPermission() {
        String[] permissions = Build.VERSION.SDK_INT >= 33
            ? new String[] { Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.POST_NOTIFICATIONS }
            : new String[] { Manifest.permission.READ_EXTERNAL_STORAGE };
        requestPermissions(permissions, PERM_REQUEST);
    }

    /** Opens the Android image picker for the Rename / Edit cover panel. */
    void pickCoverImage() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("image/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(intent, "Choose cover image"), COVER_REQUEST);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open image picker", Toast.LENGTH_SHORT).show();
        }
    }

    /** Same picker, but returns a larger image for the full-screen backdrop. */
    void pickBackdropImage() {
        pickingBackdrop = true;
        pickCoverImage();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERM_REQUEST) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            bridge.notifyPermissionResult(granted);
            if (!granted) {
                Toast.makeText(this, "Allow audio access to scan your music library", Toast.LENGTH_LONG).show();
            } else if (Build.VERSION.SDK_INT >= 33 && (grantResults.length < 2 ||
                    grantResults[1] != PackageManager.PERMISSION_GRANTED)) {
                Toast.makeText(this, "Allow notifications to see Roo7 controls in the shade", Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
        Uri uri = intent.getData();
        if (uri == null) return;
        bridge.setSharedAudio(uri);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == COVER_REQUEST) {
            boolean forBackdrop = pickingBackdrop;
            pickingBackdrop = false;
            String dataUrl = "";
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                try {
                    Bitmap bm = ImageDecoder.decodeBitmap(
                        ImageDecoder.createSource(getContentResolver(), data.getData()));
                    int max = forBackdrop ? 1024 : 512;
                    int w = bm.getWidth();
                    int h = bm.getHeight();
                    if (w > max || h > max) {
                        double scale = Math.min((double) max / w, (double) max / h);
                        bm = Bitmap.createScaledBitmap(bm,
                            Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)), true);
                    }
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    bm.compress(Bitmap.CompressFormat.JPEG, forBackdrop ? 92 : 88, out);
                    dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                    bm.recycle();
                } catch (Exception ignored) {}
            }
            final String safe = JSONObject.quote(dataUrl);
            String js = forBackdrop
                ? "window.roo7OnPickedBackdrop && window.roo7OnPickedBackdrop(" + safe + ");"
                : "window.roo7OnPickedImage && window.roo7OnPickedImage(" + safe + ");";
            webView.evaluateJavascript(js, null);
            return;
        }
        if (requestCode == FILE_REQUEST && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[] { data.getData() };
                try {
                    getContentResolver().takePersistableUriPermission(data.getData(), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {}
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        // Hardware volume keys belong to Roo7 while the app is open: they change
        // the in-app 0-200% volume instead of the Android system volume slider.
        int key = event.getKeyCode();
        if (key == KeyEvent.KEYCODE_VOLUME_UP || key == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                String direction = key == KeyEvent.KEYCODE_VOLUME_UP ? "1" : "-1";
                webView.evaluateJavascript(
                    "window.roo7OnVolumeKey && window.roo7OnVolumeKey(" + direction + ");", null);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        // Never close on the first press. The WebView owns an in-app back stack
        // (player sheet, dialogs, views, tabs) and only calls closeApp() after a
        // second confirmation press on the main screen.
        if (webView != null) {
            webView.evaluateJavascript("window.roo7OnBack && window.roo7OnBack();", null);
        }
    }

    @Override
    protected void onDestroy() {
        if (bridge != null) bridge.destroy();
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.destroy();
        }
        super.onDestroy();
    }
}
