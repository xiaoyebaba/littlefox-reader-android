package cn.littlefox.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.webkit.*;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import org.json.JSONArray;
import org.json.JSONObject;

public final class TextbookActivity extends Activity {
    private static final int PICK = 30;
    private static final String ENGINE = "https://ocr.invalid/native-ocr.html";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler timer = new Handler(Looper.getMainLooper());
    private LinearLayout results;
    private TextView status;
    private Button previous, next;
    private ImageView preview;
    private FrameLayout pageView;
    private JSONArray shelf;
    private JSONObject book;
    private boolean canSaveBook;
    private View selectedLine;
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
        LinearLayout library = new LinearLayout(this);
        library.addView(button("我的课本", this::showShelf), new LinearLayout.LayoutParams(0, -2, 1));
        Button importButton = button("导入教材", this::choose);
        library.addView(importButton, new LinearLayout.LayoutParams(0, -2, 1));
        library.addView(button("电子教材", this::showCatalog), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(library);
        LinearLayout controls = new LinearLayout(this);
        previous = button("上一页", () -> openPage(page - 1));
        next = button("下一页", () -> openPage(page + 1));
        controls.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(controls);
        status = new TextView(this);
        status.setPadding(dp(16), dp(8), dp(16), dp(8));
        status.setText("从书架打开课本，或导入 PDF 和照片");
        root.addView(status);
        scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), 0, dp(16), dp(16));
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        pageView = new FrameLayout(this);
        preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pageView.addView(preview, new FrameLayout.LayoutParams(-1, -2));
        body.addView(pageView, new LinearLayout.LayoutParams(-1, -2));
        body.addView(results);
        preview.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) layoutHotspots();
        });
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        try { shelf = new JSONArray(getPreferences(MODE_PRIVATE).getString("books", "[]")); }
        catch (org.json.JSONException error) { shelf = new JSONArray(); }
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
                    if (document != null && busy) openPage(page);
                }
            }
        });
        engine.loadUrl(ENGINE);
    }

    private void choose() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"})
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(pick, PICK); }
        catch (android.content.ActivityNotFoundException e) { status.setText("无法打开系统文件选择器"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) return;
        JSONArray sources = new JSONArray();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                Uri uri = data.getClipData().getItemAt(i).getUri();
                if (uri != null) sources.put(uri.toString());
            }
        } else if (data.getData() != null) sources.put(data.getData().toString());
        if (sources.length() == 0) return;
        Uri first = Uri.parse(sources.optString(0));
        String title = documentTitle(first);
        boolean isPdf = "application/pdf".equals(getContentResolver().getType(first)) ||
            title.toLowerCase(Locale.ROOT).endsWith(".pdf");
        if (sources.length() > 1) {
            for (int i = 0; i < sources.length(); i++) {
                String type = getContentResolver().getType(Uri.parse(sources.optString(i)));
                if (type == null || !type.startsWith("image/")) {
                    Toast.makeText(this, "每次选一本 PDF，或选择同一本课本的多张照片", Toast.LENGTH_LONG).show();
                    return;
                }
            }
        }
        canSaveBook = true;
        for (int i = 0; i < sources.length(); i++) {
            Uri uri = Uri.parse(sources.optString(i));
            try { getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); }
            catch (SecurityException error) { canSaveBook = false; }
        }
        book = new JSONObject();
        try {
            book.put("title", sources.length() > 1 ? title + " 等 " + sources.length() + " 张" : title);
            book.put("sources", sources);
            book.put("pdf", isPdf);
        } catch (org.json.JSONException error) { throw new IllegalStateException(error); }
        document = first;
        pdf = isPdf;
        page = 0;
        total = 0;
        openPage(0);
    }

    private String documentTitle(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
        } catch (RuntimeException ignored) { }
        return "导入课本";
    }

    private void showShelf() {
        String[] titles = new String[shelf.length() + 1];
        for (int i = 0; i < shelf.length(); i++) titles[i] = shelf.optJSONObject(i).optString("title");
        titles[shelf.length()] = "导入 PDF 或照片";
        new AlertDialog.Builder(this).setTitle("我的课本").setItems(titles, (d, which) -> {
            if (which == shelf.length()) { choose(); return; }
            book = shelf.optJSONObject(which);
            document = Uri.parse(book.optJSONArray("sources").optString(0));
            pdf = book.optBoolean("pdf");
            canSaveBook = true;
            total = book.optInt("pages");
            page = Math.max(0, Math.min(book.optInt("page"), total - 1));
            openPage(page);
        }).setNegativeButton("关闭", null).show();
    }

    private void showCatalog() {
        new AlertDialog.Builder(this).setTitle("人教版英语（PEP）三年级上册")
            .setMessage("人民教育出版社 · 三年级起点\n\n可在人教社电子教材站查找这本书。已有 PDF 时，选择「导入教材」加入书架。")
            .setPositiveButton("打开人教社教材站", (dialog, which) -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://jc.pep.com.cn/")));
                } catch (android.content.ActivityNotFoundException error) {
                    Toast.makeText(this, "没有可用的浏览器", Toast.LENGTH_SHORT).show();
                }
            })
            .setNeutralButton("导入教材", (dialog, which) -> choose())
            .setNegativeButton("关闭", null).show();
    }

    private void savePosition() {
        if (!canSaveBook || book == null) return;
        try {
            book.put("page", page);
            book.put("pages", total);
            String key = book.getJSONArray("sources").toString();
            for (int i = 0; i < shelf.length(); i++) {
                if (key.equals(shelf.getJSONObject(i).getJSONArray("sources").toString())) {
                    shelf.put(i, book);
                    getPreferences(MODE_PRIVATE).edit().putString("books", shelf.toString()).apply();
                    return;
                }
            }
            shelf.put(book);
            getPreferences(MODE_PRIVATE).edit().putString("books", shelf.toString()).apply();
        } catch (org.json.JSONException error) { android.util.Log.w("LittleFoxOCR", "Could not save book", error); }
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
        pageView.removeViews(1, pageView.getChildCount() - 1);
        selectedLine = null;
        preview.setImageDrawable(null);
        scroll.scrollTo(0, 0);
        status.setText("正在读取教材并识别英文…");
        timer.postDelayed(() -> {
            if (id == job && busy) {
                ++job;
                busy = false;
                updateButtons();
                status.setText("识别超时，请重试或换一张清晰的照片");
                ready = false;
                engine.destroy();
                createEngine();
            }
        }, 45000);
        if (!ready) return;
        JSONArray sources = book.optJSONArray("sources");
        boolean isPdf = pdf;
        Uri source = isPdf ? document : Uri.parse(sources.optString(number));
        io.execute(() -> {
            try {
                int count = sources.length();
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
                    savePosition();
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
                JSONObject item = lines.getJSONObject(i);
                String line = item.getString("text");
                RectF bounds = new RectF(fraction(item, "left"), fraction(item, "top"),
                    fraction(item, "right"), fraction(item, "bottom"));
                if (bounds.isEmpty()) continue;
                View hotspot = new View(this);
                hotspot.setTag(bounds);
                hotspot.setContentDescription(line);
                hotspot.setFocusable(true);
                hotspot.setOnClickListener(v -> speakLine(line, hotspot));
                pageView.addView(hotspot, new FrameLayout.LayoutParams(0, 0));
                Button row = button(line, () -> speakLine(line, hotspot));
                row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
                results.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            layoutHotspots();
        } catch (Exception error) { status.setText("识别结果无法读取"); }
    }

    private static float fraction(JSONObject item, String key) throws org.json.JSONException {
        return (float) Math.max(0, Math.min(1, item.getDouble(key)));
    }

    private void layoutHotspots() {
        if (preview.getDrawable() == null || preview.getWidth() == 0) return;
        RectF image = new RectF(preview.getDrawable().getBounds());
        preview.getImageMatrix().mapRect(image);
        for (int i = 1; i < pageView.getChildCount(); i++) {
            View hotspot = pageView.getChildAt(i);
            RectF box = (RectF) hotspot.getTag();
            int left = (int) (image.left + box.left * image.width());
            int top = (int) (image.top + box.top * image.height());
            int right = (int) Math.ceil(image.left + box.right * image.width());
            int bottom = (int) Math.ceil(image.top + box.bottom * image.height());
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(right - left, bottom - top);
            params.leftMargin = left;
            params.topMargin = top;
            hotspot.setLayoutParams(params);
        }
    }

    private void speakLine(String text, View hotspot) {
        if (selectedLine != null) selectedLine.setBackgroundColor(Color.TRANSPARENT);
        selectedLine = hotspot;
        hotspot.setBackgroundColor(0x704FCBA6);
        if (!voiceReady || voice.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ocr") == TextToSpeech.ERROR) {
            Toast.makeText(this, "系统英文语音不可用", Toast.LENGTH_SHORT).show();
        }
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
