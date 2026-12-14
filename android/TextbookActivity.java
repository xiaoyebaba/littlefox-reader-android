package cn.littlefox.reader;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.*;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import org.json.JSONArray;

public final class TextbookActivity extends Activity {
    private static final int PICK = 30;
    private static final String ENGINE = "https://ocr.invalid/native-ocr.html";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler timer = new Handler(Looper.getMainLooper());
    private LinearLayout results;
    private TextView status;
    private Button previous, next;
    private ImageView preview;
    private WebView engine;
    private Uri document;
    private boolean pdf, ready, busy, voiceReady;
    private int page, total, job;
    private TextToSpeech voice;
    private ScrollView scroll;

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private Button button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label); b.setAllCaps(false); b.setOnClickListener(v -> action.run());
        return b;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        root.addView(button("选择照片或 PDF", this::choose));
        LinearLayout controls = new LinearLayout(this);
        previous = button("上一页", () -> openPage(page - 1));
        next = button("下一页", () -> openPage(page + 1));
        controls.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(controls);
        status = new TextView(this);
        status.setPadding(dp(16), dp(8), dp(16), dp(8));
        status.setText("尚未导入教材");
        root.addView(status);
        scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), 0, dp(16), dp(16));
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        body.addView(results);
        preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setMaxHeight(dp(340));
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        body.addView(preview, new LinearLayout.LayoutParams(-1, -2));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        updateButtons();
        createEngine();
        voice = new TextToSpeech(this, code -> timer.post(() -> {
            if (voice != null && code == TextToSpeech.SUCCESS) voiceReady = voice.setLanguage(Locale.US) >= 0;
        }));
    }

    private void createEngine() {
        engine = new WebView(this);
        WebSettings settings = engine.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        engine.addJavascriptInterface(new Object() {
            @JavascriptInterface public void result(int id, String json, boolean failed) {
                timer.post(() -> display(id, json, failed));
            }
        }, "NativeOcr");
        engine.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                for (String asset : new String[]{"native-ocr.html", "native-ocr.js", "reader.js", "engine.js", "tesseract.min.js"}) {
                    if (!url.equals("https://ocr.invalid/" + asset)) continue;
                    try {
                        return new WebResourceResponse(asset.endsWith(".js") ? "application/javascript" : "text/html",
                            "UTF-8", getAssets().open(asset));
                    } catch (IOException ignored) { break; }
                }
                return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", null,
                    new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (ENGINE.equals(url) && !ready) {
                    ready = true;
                    if (document != null) openPage(page);
                }
            }
        });
        engine.loadUrl(ENGINE);
    }

    private void choose() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"});
        try { startActivityForResult(pick, PICK); }
        catch (android.content.ActivityNotFoundException e) { status.setText("无法打开系统文件选择器"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null || data.getData() == null) return;
        document = data.getData();
        pdf = "application/pdf".equals(getContentResolver().getType(document));
        page = 0;
        total = 0;
        openPage(0);
    }

    private void updateButtons() {
        previous.setEnabled(!busy && page > 0);
        next.setEnabled(!busy && page + 1 < total);
    }

    private void openPage(int number) {
        int id = ++job;
        busy = true;
        if (voice != null) voice.stop();
        updateButtons();
        results.removeAllViews();
        preview.setImageDrawable(null);
        scroll.scrollTo(0, 0);
        status.setText("正在读取教材并识别英文…");
        timer.postDelayed(() -> {
            if (id == job && busy) {
                ++job;
                busy = false;
                document = null;
                page = total = 0;
                updateButtons();
                status.setText("识别超时，请重试或换一张清晰的照片");
                ready = false;
                engine.destroy();
                createEngine();
            }
        }, 45000);
        if (!ready) return;
        Uri source = document;
        boolean isPdf = pdf;
        io.execute(() -> {
            try {
                int count = 1;
                Bitmap bitmap;
                if (isPdf) {
                    ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(source, "r");
                    if (fd == null) throw new IOException("Missing file");
                    PdfRenderer renderer;
                    try { renderer = new PdfRenderer(fd); }
                    catch (Exception e) { fd.close(); throw e; }
                    try (PdfRenderer file = renderer; PdfRenderer.Page selected = file.openPage(number)) {
                        count = file.getPageCount();
                        float scale = 1800f / Math.max(selected.getWidth(), selected.getHeight());
                        bitmap = Bitmap.createBitmap(Math.max(1, Math.round(selected.getWidth() * scale)),
                            Math.max(1, Math.round(selected.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                        bitmap.eraseColor(Color.WHITE);
                        selected.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    }
                } else bitmap = decode(source);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, bytes)) throw new IOException("Image encode failed");
                String encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
                final int pages = count;
                runOnUiThread(() -> {
                    if (id != job || isDestroyed()) { bitmap.recycle(); return; }
                    page = number;
                    total = pages;
                    preview.setImageBitmap(bitmap);
                    engine.evaluateJavascript("fragments.length=0", null);
                    for (int i = 0; i < encoded.length(); i += 32768)
                        engine.evaluateJavascript("fragments.push('" + encoded.substring(i, Math.min(i + 32768, encoded.length())) + "')", null);
                    engine.evaluateJavascript("scanNative(" + id + ")", null);
                });
            } catch (Exception error) {
                android.util.Log.w("LittleFoxOCR", "Could not read textbook page", error);
                runOnUiThread(() -> display(id, "[]", true));
            }
        });
    }

    private Bitmap decode(Uri source) throws IOException {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), source), (decoder, info, input) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                float factor = Math.min(1f, 1800f / Math.max(w, h));
                decoder.setTargetSize(Math.max(1, Math.round(w * factor)), Math.max(1, Math.round(h * factor)));
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(source)) { BitmapFactory.decodeStream(in, null, options); }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1800) options.inSampleSize *= 2;
        try (InputStream in = getContentResolver().openInputStream(source)) {
            Bitmap bitmap = BitmapFactory.decodeStream(in, null, options);
            if (bitmap == null) throw new IOException("Invalid image");
            return bitmap;
        }
    }

    private void display(int id, String json, boolean failed) {
        if (id != job || isDestroyed()) return;
        busy = false;
        updateButtons();
        if (failed) { status.setText("读取或识别失败，请换一张照片或选择未加密的 PDF"); return; }
        try {
            JSONArray lines = new JSONArray(json);
            status.setText("第 " + (page + 1) + " / " + total + " 页 · " +
                (lines.length() == 0 ? "未识别到英文" : lines.length() + " 行英文"));
            for (int i = 0; i < lines.length(); i++) {
                String line = lines.getString(i);
                Button row = button(line, () -> {
                    if (voiceReady) voice.speak(line, TextToSpeech.QUEUE_FLUSH, null, "ocr");
                    else Toast.makeText(this, "系统英文语音不可用", Toast.LENGTH_SHORT).show();
                });
                row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
                results.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
        } catch (Exception error) { status.setText("识别结果无法读取"); }
    }

    @Override protected void onStop() { if (voice != null) voice.stop(); super.onStop(); }

    @Override protected void onDestroy() {
        ++job;
        timer.removeCallbacksAndMessages(null);
        io.shutdownNow();
        if (engine != null) engine.destroy();
        if (voice != null) { voice.shutdown(); voice = null; }
        super.onDestroy();
    }
}
