package cn.littlefox.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.speech.tts.TextToSpeech;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Native textbook shelf, public textbook catalog, and offline page reader. */
public final class BookLibraryActivity extends Activity {
    private static final int PICK = 30;
    private static final String[] CATALOG_URLS = {
        "https://hf-mirror.com/datasets/xioaye/scanread-updates/resolve/main/catalog.json",
        "https://huggingface.co/datasets/xioaye/scanread-updates/resolve/main/catalog.json?download=true"
    };
    private static final String OCR_URL = "https://ocr.invalid/native-ocr.html";
    private static final int GREEN = Color.rgb(18, 145, 111);
    private static final int INK = Color.rgb(35, 57, 54);
    private static final int MUTED = Color.rgb(104, 122, 116);
    private static final int PAPER = Color.rgb(247, 248, 242);
    private static final int MAX_PAGE_BYTES = 16 * 1024 * 1024;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService pageWorker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Book> books = new ArrayList<>();
    private final List<Book> catalog = new ArrayList<>();
    private LinearLayout root;
    private LinearLayout header;
    private LinearLayout body;
    private TextView headerTitle;
    private ScrollView bodyScroll;
    private Spinner gradePicker;
    private Spinner termPicker;
    private TextView catalogStatus;
    private EditText catalogSearch;
    private WebView ocr;
    private TextToSpeech voice;
    private FrameLayout pageFrame;
    private ImageView pageImage;
    private TextView readerStatus;
    private TextView pageCounter;
    private Button prevPage;
    private Button nextPage;
    private View speakingHotspot;
    private Book current;
    private boolean ocrReady;
    private boolean voiceReady;
    private boolean downloading;
    private volatile boolean cancelDownload;
    private int pageIndex;
    private int pageCount;
    private int ocrJob;
    private boolean readingPage;
    private Runnable pendingOcr;
    private Runnable pageTimeout;
    private Button readerAction;
    private Button backButton, settingsButton;
    private AppUpdater updater;
    private String screen = "shelf";
    private boolean catalogLoaded;
    private JSONArray recognizedLines = new JSONArray();
    private static final String[] GRADES = {"一年级", "二年级", "三年级", "四年级", "五年级", "六年级"};
    private static final String[] TERMS = {"上册", "下册"};

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= 26) getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        readShelf();
        buildBase();
        voice = new TextToSpeech(this, result -> main.post(() -> {
            if (voice == null || result != TextToSpeech.SUCCESS) return;
            voiceReady = voice.setLanguage(Locale.US) >= 0;
            voice.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                @Override public void onStart(String id) { android.util.Log.d("LittleFoxVoice", "Started reading textbook line"); }
                @Override public void onDone(String id) { android.util.Log.d("LittleFoxVoice", "Finished reading textbook line"); }
                @Override public void onError(String id) {
                    main.post(() -> {
                        if (!isDestroyed() && "reader".equals(screen)) showVoiceError();
                    });
                }
            });
        }));
        showShelf();
        updater = new AppUpdater(this, state);
        updater.check(false);
    }

    private void readShelf() {
        try {
            String shelfData = getPreferences(MODE_PRIVATE).getString("books", "");
            if (shelfData.isEmpty()) {
                shelfData = getSharedPreferences(TextbookActivity.class.getSimpleName() + "_preferences", MODE_PRIVATE)
                    .getString("books", "[]");
            }
            JSONArray saved = new JSONArray(shelfData);
            for (int i = 0; i < saved.length(); i++) {
                JSONObject value = saved.optJSONObject(i);
                if (value != null && value.has("title")) books.add(new Book(value));
            }
        } catch (JSONException error) { android.util.Log.w("LittleFoxBooks", "Invalid shelf", error); }
    }

    private void saveShelf() {
        JSONArray values = new JSONArray();
        for (Book book : books) values.put(book.toJson());
        getPreferences(MODE_PRIVATE).edit().putString("books", values.toString()).apply();
    }

    private void buildBase() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(6), dp(16), dp(6));
        header.setBackgroundColor(Color.WHITE);
        backButton = button("‹", this::onBackPressed);
        backButton.setContentDescription("返回书架");
        backButton.setTextSize(26);
        header.addView(backButton, new LinearLayout.LayoutParams(dp(48), dp(48)));
        headerTitle = text("我的课本", 19, INK);
        headerTitle.setTypeface(null, 1);
        headerTitle.setPadding(dp(8), 0, 0, 0);
        headerTitle.setMaxLines(1);
        headerTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(headerTitle, new LinearLayout.LayoutParams(0, dp(48), 1));
        settingsButton = button("更多", this::showSettings);
        header.addView(settingsButton, new LinearLayout.LayoutParams(-2, dp(48)));
        root.addView(header, new LinearLayout.LayoutParams(-1, dp(60)));
        bodyScroll = new ScrollView(this);
        bodyScroll.setFillViewport(true);
        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(24));
        bodyScroll.addView(body);
        root.addView(bodyScroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        root.requestApplyInsets();
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private Button button(String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(INK);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setMinWidth(0);
        button.setPadding(dp(10), dp(4), dp(10), dp(4));
        button.setBackground(shape(Color.WHITE, 16));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private TextView section(String value) {
        TextView label = text(value, 19, INK);
        label.setTypeface(null, 1);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(42));
        params.topMargin = dp(12);
        body.addView(label, params);
        return label;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(12), dp(12));
        card.setBackground(shape(Color.WHITE, 18));
        return card;
    }

    private void showShelf() {
        cancelPage();
        screen = "shelf";
        backButton.setVisibility(View.GONE);
        settingsButton.setVisibility(View.VISIBLE);
        headerTitle.setText("我的课本");
        body.removeAllViews();
        TextView intro = text("家长导入或下载教材，孩子打开书架后可离线点读。", 14, MUTED);
        intro.setGravity(Gravity.TOP);
        body.addView(intro, new LinearLayout.LayoutParams(-1, dp(48)));
        LinearLayout actions = row();
        Button online = button("电子教材", this::showCatalog);
        online.setTextColor(Color.WHITE);
        online.setBackground(shape(GREEN, 16));
        actions.addView(online, new LinearLayout.LayoutParams(0, dp(52), 1));
        Button local = button("导入 PDF / 照片", this::chooseFiles);
        LinearLayout.LayoutParams localParams = new LinearLayout.LayoutParams(0, dp(52), 1);
        localParams.leftMargin = dp(8);
        actions.addView(local, localParams);
        body.addView(actions);
        section("已下载和导入");
        if (books.isEmpty()) {
            LinearLayout empty = card();
            TextView message = text("书架还是空的", 17, INK);
            message.setTypeface(null, 1);
            empty.addView(message, new LinearLayout.LayoutParams(-1, dp(34)));
            empty.addView(text("先下载一本电子教材，或导入学校发的 PDF 和照片。", 14, MUTED));
            body.addView(empty);
            return;
        }
        for (Book book : new ArrayList<>(books)) addBookCard(book);
    }

    private void showSettings() {
        new AlertDialog.Builder(this).setTitle("更多")
            .setItems(new String[]{"检查软件更新", "示例课文与生词本"}, (dialog, which) -> {
                if (which == 0) updater.check(true);
                else startActivity(new Intent(this, MainActivity.class));
            }).show();
    }

    private void addBookCard(Book book) {
        LinearLayout card = card();
        LinearLayout titleRow = row();
        TextView title = text(book.title, 17, INK);
        title.setTypeface(null, 1);
        title.setMaxLines(2);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button remove = button("⋮", () -> new AlertDialog.Builder(this).setItems(
            new String[]{"打开课本", "从书架移除"}, (dialog, which) -> {
                if (which == 0) openBook(book);
                else removeBook(book);
            }).show());
        titleRow.addView(remove, new LinearLayout.LayoutParams(dp(46), dp(44)));
        card.addView(titleRow);
        card.addView(text(book.subtitle(), 13, MUTED));
        LinearLayout footer = row();
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgress(100);
        footer.addView(progress, new LinearLayout.LayoutParams(0, dp(5), 1));
        TextView pages = text(book.pages + " 页", 12, MUTED);
        pages.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        footer.addView(pages, new LinearLayout.LayoutParams(dp(58), dp(32)));
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(-1, dp(32));
        footerParams.topMargin = dp(6);
        card.addView(footer, footerParams);
        card.setOnClickListener(view -> openBook(book));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        body.addView(card, params);
    }

    private void removeBook(Book book) {
        books.remove(book);
        saveShelf();
        File directory = book.directory(this);
        deleteTree(directory);
        showShelf();
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        file.delete();
    }

    private void showCatalog() {
        screen = "catalog";
        backButton.setVisibility(View.VISIBLE);
        settingsButton.setVisibility(View.GONE);
        headerTitle.setText("电子教材");
        body.removeAllViews();
        TextView intro = text("选择年级和册次，教材下载后可离线点读。", 14, MUTED);
        body.addView(intro, new LinearLayout.LayoutParams(-1, dp(38)));
        LinearLayout filters = row();
        gradePicker = spinner(GRADES, "三年级");
        termPicker = spinner(TERMS, "上册");
        filters.addView(gradePicker, new LinearLayout.LayoutParams(0, dp(52), 1));
        LinearLayout.LayoutParams termParams = new LinearLayout.LayoutParams(0, dp(52), 1);
        termParams.leftMargin = dp(8);
        filters.addView(termPicker, termParams);
        body.addView(filters);
        catalogStatus = text("正在读取教材目录…", 13, MUTED);
        body.addView(catalogStatus, new LinearLayout.LayoutParams(-1, dp(42)));
        catalogSearch = new EditText(this);
        catalogSearch.setSingleLine(true);
        catalogSearch.setTextSize(15);
        catalogSearch.setPadding(dp(14), 0, dp(14), 0);
        catalogSearch.setHint("搜索出版社或教材版本，例如 PEP");
        catalogSearch.setBackground(shape(Color.WHITE, 14));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(50));
        searchParams.bottomMargin = dp(8);
        body.addView(catalogSearch, searchParams);
        catalogSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { renderCatalog(); }
            @Override public void afterTextChanged(Editable text) { }
        });
        gradePicker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) { renderCatalog(); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        termPicker.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) { renderCatalog(); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        if (!catalogLoaded) loadCatalog(); else renderCatalog();
    }

    private Spinner spinner(String[] values, String selected) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        for (int i = 0; i < values.length; i++) if (values[i].equals(selected)) spinner.setSelection(i);
        spinner.setBackground(shape(Color.WHITE, 14));
        return spinner;
    }

    private void loadCatalog() {
        catalogStatus.setText("正在连接教材目录…");
        worker.execute(() -> {
            try {
                String json = loadCatalogText();
                JSONObject root = new JSONObject(json);
                JSONArray entries = root.getJSONArray("books");
                List<Book> loaded = new ArrayList<>();
                for (int i = 0; i < entries.length(); i++) {
                    JSONObject item = entries.optJSONObject(i);
                    if (item == null || !"小学".equals(item.optString("xd")) ||
                            !"英语".equals(item.optString("xk"))) continue;
                    String base = item.optString("p");
                    if (!validPageBase(base)) continue;
                    int pages = item.optInt("n");
                    if (pages < 1 || pages > 200) continue;
                    loaded.add(Book.online(item, base, pages));
                }
                catalog.clear();
                catalog.addAll(loaded);
                catalogLoaded = true;
                main.post(this::renderCatalog);
            } catch (Exception error) {
                android.util.Log.w("LittleFoxBooks", "Catalog load failed", error);
                main.post(() -> catalogStatus.setText("教材目录连接失败。检查网络后点此重试。"));
            }
        });
    }

    private static String loadCatalogText() throws Exception {
        IOException last = null;
        for (String address : CATALOG_URLS) {
            try { return httpText(address, 20 * 1024 * 1024); }
            catch (IOException error) { last = error; }
        }
        throw last == null ? new IOException("教材目录不可用") : last;
    }

    private void renderCatalog() {
        if (!"catalog".equals(screen) || catalogStatus == null) return;
        if (!catalogLoaded) {
            if (catalog.isEmpty()) catalogStatus.setOnClickListener(view -> loadCatalog());
            return;
        }
        body.removeViews(4, Math.max(0, body.getChildCount() - 4));
        String grade = String.valueOf(gradePicker.getSelectedItem());
        String term = String.valueOf(termPicker.getSelectedItem());
        List<Book> visible = new ArrayList<>();
        String query = catalogSearch.getText().toString().trim().toLowerCase(Locale.ROOT);
        for (Book book : catalog) if (grade.equals(book.grade) && term.equals(book.term) &&
                (query.isEmpty() || (book.title + " " + book.publisher + " " + book.edition).toLowerCase(Locale.ROOT).contains(query))) visible.add(book);
        Collections.sort(visible, Comparator.comparing(book -> book.title + book.publisher + book.edition));
        catalogStatus.setText(visible.size() + " 本英语教材 · " + grade + term);
        if (visible.isEmpty()) {
            TextView empty = text("这个年级和册次暂时没有目录项。", 14, MUTED);
            body.addView(empty, new LinearLayout.LayoutParams(-1, dp(64)));
            return;
        }
        for (Book book : visible) addCatalogCard(book);
    }

    private void addCatalogCard(Book book) {
        LinearLayout item = card();
        TextView title = text(book.title, 16, INK);
        title.setTypeface(null, 1);
        title.setMaxLines(2);
        item.addView(title, new LinearLayout.LayoutParams(-1, dp(48)));
        item.addView(text(book.publisher + " · " + book.grade + book.term +
            (book.edition.isEmpty() ? "" : " · " + book.edition) + " · " + book.pages + " 页", 13, MUTED));
        LinearLayout actions = row();
        TextView size = text(book.estimatedSize(), 12, MUTED);
        actions.addView(size, new LinearLayout.LayoutParams(0, dp(44), 1));
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(book.pages);
        progress.setVisibility(View.GONE);
        actions.addView(progress, new LinearLayout.LayoutParams(0, dp(5), 1));
        TextView state = text("", 12, MUTED);
        actions.addView(state, new LinearLayout.LayoutParams(dp(82), dp(34)));
        final Button[] downloadRef = new Button[1];
        downloadRef[0] = button(localBook(book) ? "打开" : "下载", () -> {
            if (localBook(book)) openBook(book);
            else downloadBook(book, downloadRef[0], state, progress);
        });
        downloadRef[0].setTextColor(Color.WHITE);
        downloadRef[0].setBackground(shape(GREEN, 14));
        actions.addView(downloadRef[0], new LinearLayout.LayoutParams(dp(88), dp(44)));
        item.addView(actions);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(10);
        body.addView(item, params);
        if (localBook(book)) state.setText("已下载");
    }

    private boolean localBook(Book book) {
        File metadata = new File(book.directory(this), "book.json");
        return metadata.isFile() && metadata.length() > 8;
    }

    private void downloadBook(Book book, Button button, TextView state, ProgressBar progress) {
        if (downloading) { Toast.makeText(this, "已有一本教材正在下载", Toast.LENGTH_SHORT).show(); return; }
        downloading = true;
        cancelDownload = false;
        button.setEnabled(true);
        button.setText("暂停");
        button.setOnClickListener(view -> {
            cancelDownload = true;
            button.setEnabled(false);
            button.setText("暂停中");
            state.setText("正在暂停…");
        });
        progress.setVisibility(View.VISIBLE);
        state.setText("准备下载");
        worker.execute(() -> {
            File directory = book.directory(this);
            boolean success = false;
            String failure = "";
            int completed = 0;
            try {
                if (!directory.exists() && !directory.mkdirs()) throw new IOException("无法创建书籍目录");
                for (int i = 1; i <= book.pages; i++) {
                    if (cancelDownload || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已取消");
                    File pageFile = new File(directory, pageName(i));
                    if (pageFile.isFile() && pageFile.length() > 1024) { completed++; continue; }
                    String pageUrl = book.pageBase + i + ".jpg";
                    downloadPage(pageUrl, pageFile);
                    completed++;
                    int shown = completed;
                    main.post(() -> {
                        progress.setProgress(shown);
                        state.setText(shown + " / " + book.pages + " 页");
                    });
                }
                JSONObject metadata = book.toJson();
                metadata.put("kind", "online");
                metadata.put("page", 0);
                writeAtomic(new File(directory, "book.json"), metadata.toString().getBytes("UTF-8"));
                success = true;
            } catch (Exception error) {
                failure = error.getMessage() == null ? "下载失败" : error.getMessage();
                android.util.Log.w("LittleFoxBooks", "Book download failed at page " + (completed + 1), error);
            }
            boolean completedAll = success;
            String errorText = failure;
            main.post(() -> {
                downloading = false;
                button.setEnabled(true);
                progress.setVisibility(View.GONE);
                if (completedAll) {
                    if (!books.contains(book)) books.add(book);
                    saveShelf();
                    state.setText("已下载");
                    button.setText("打开");
                    button.setOnClickListener(view -> openBook(book));
                    Toast.makeText(this, "已下载到我的课本", Toast.LENGTH_SHORT).show();
                } else {
                    state.setText(cancelDownload ? "已暂停" : "未完成，可续传");
                    button.setText("继续");
                    button.setOnClickListener(view -> downloadBook(book, button, state, progress));
                    if (!cancelDownload) Toast.makeText(this, "下载未完成：" + errorText, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private static String pageName(int number) { return String.format(Locale.US, "%03d.jpg", number); }

    private void downloadPage(String address, File destination) throws Exception {
        if (!validPageUrl(address)) throw new IOException("不支持的教材图片地址");
        File part = new File(destination.getAbsolutePath() + ".part");
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(address).openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(45000);
                connection.setInstanceFollowRedirects(true);
                connection.setRequestProperty("User-Agent", "LittleFox-Android/1.2");
                connection.setRequestProperty("Referer", "https://basic.smartedu.cn/");
                int response = connection.getResponseCode();
                if (response != 200) throw new IOException("HTTP " + response);
                String type = connection.getContentType();
                if (type != null && !type.toLowerCase(Locale.ROOT).startsWith("image/")) throw new IOException("返回内容不是教材图片");
                long expected = connection.getContentLengthLong();
                if (expected > MAX_PAGE_BYTES) throw new IOException("教材页面文件过大");
                try (InputStream input = connection.getInputStream(); OutputStream output = new FileOutputStream(part)) {
                    byte[] buffer = new byte[32768];
                    int count;
                    long written = 0;
                    while ((count = input.read(buffer)) != -1) {
                        if (cancelDownload || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("已暂停");
                        written += count;
                        if (written > MAX_PAGE_BYTES) throw new IOException("教材页面文件过大");
                        output.write(buffer, 0, count);
                    }
                    if (expected >= 0 && written != expected) throw new IOException("教材页面下载不完整");
                    if (written < 1024) throw new IOException("教材页面文件为空");
                }
                BitmapFactory.Options check = new BitmapFactory.Options();
                check.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(part.getAbsolutePath(), check);
                if (check.outWidth <= 0 || check.outHeight <= 0) throw new IOException("教材页面图片无效");
                if (!part.renameTo(destination)) {
                    try (InputStream input = new java.io.FileInputStream(part); OutputStream output = new FileOutputStream(destination)) {
                        byte[] buffer = new byte[32768];
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    }
                    part.delete();
                }
                return;
            } catch (IOException error) {
                last = error;
                part.delete();
                if (cancelDownload || attempt == 2) break;
            } finally { if (connection != null) connection.disconnect(); }
        }
        throw last == null ? new IOException("教材下载失败") : last;
    }

    private static void writeAtomic(File destination, byte[] data) throws IOException {
        File temporary = new File(destination.getAbsolutePath() + ".part");
        try (OutputStream output = new FileOutputStream(temporary)) { output.write(data); output.flush(); }
        if (!temporary.renameTo(destination)) {
            try (InputStream input = new java.io.FileInputStream(temporary); OutputStream output = new FileOutputStream(destination)) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            }
            temporary.delete();
        }
    }

    private static boolean validPageBase(String value) {
        if (value == null || !value.startsWith("https://") || !value.endsWith("/")) return false;
        try {
            String host = new URL(value).getHost().toLowerCase(Locale.ROOT);
            return host.endsWith(".ykt.cbern.com.cn") && value.length() < 2048;
        } catch (Exception ignored) { return false; }
    }

    private static boolean validPageUrl(String value) {
        try {
            URL url = new URL(value);
            String host = url.getHost().toLowerCase(Locale.ROOT);
            return "https".equals(url.getProtocol()) && host.endsWith(".ykt.cbern.com.cn") && url.getPort() == -1;
        } catch (Exception ignored) { return false; }
    }

    private static String httpText(String address, int maxBytes) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(25000);
        connection.setRequestProperty("User-Agent", "LittleFox-Android/1.2");
        try {
            int response = connection.getResponseCode();
            if (response != 200) throw new IOException("HTTP " + response);
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[32768];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (output.size() + count > maxBytes) throw new IOException("目录文件过大");
                    output.write(buffer, 0, count);
                }
                return new String(output.toByteArray(), "UTF-8");
            }
        } finally { connection.disconnect(); }
    }

    private void chooseFiles() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "image/*"})
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(picker, PICK); }
        catch (android.content.ActivityNotFoundException error) { Toast.makeText(this, "无法打开文件选择器", Toast.LENGTH_SHORT).show(); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == AppUpdater.INSTALL_PERMISSION) {
            updater.permissionReturned();
            return;
        }
        if (requestCode != PICK || resultCode != RESULT_OK || data == null) return;
        List<Uri> selected = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                Uri uri = data.getClipData().getItemAt(i).getUri();
                if (uri != null) selected.add(uri);
            }
        } else if (data.getData() != null) selected.add(data.getData());
        if (selected.isEmpty()) return;
        String title = displayName(selected.get(0));
        String mime = getContentResolver().getType(selected.get(0));
        boolean isPdf = "application/pdf".equals(mime) || title.toLowerCase(Locale.ROOT).endsWith(".pdf");
        if (selected.size() > 1) for (Uri uri : selected) {
            String type = getContentResolver().getType(uri);
            if (type == null || !type.startsWith("image/")) {
                Toast.makeText(this, "一次选择一本 PDF，或同一本书的多张照片", Toast.LENGTH_LONG).show();
                return;
            }
        }
        List<Uri> chosen = new ArrayList<>(selected);
        boolean pdfFile = isPdf;
        String bookName = chosen.size() > 1 ? title + "（" + chosen.size() + " 张）" : title;
        LinearLayout progressLayout = new LinearLayout(this);
        progressLayout.setOrientation(LinearLayout.VERTICAL);
        progressLayout.setPadding(dp(24), dp(12), dp(24), dp(12));
        TextView label = text("正在把教材保存到本机…", 14, MUTED);
        progressLayout.addView(label);
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressLayout.addView(progress);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("导入教材").setView(progressLayout).setCancelable(false).show();
        worker.execute(() -> {
            Book imported = null;
            String errorMessage = null;
            try {
                File directory = new File(getFilesDir(), "books/import-" + System.currentTimeMillis());
                if (!directory.mkdirs()) throw new IOException("无法创建书籍目录");
                JSONArray pages = new JSONArray();
                if (pdfFile) {
                    copyUri(chosen.get(0), new File(directory, "book.pdf"));
                    pages.put("book.pdf");
                } else {
                    int index = 0;
                    for (Uri uri : chosen) {
                        index++;
                        File image = new File(directory, pageName(index));
                        copyUri(uri, image);
                        pages.put(image.getName());
                        int current = index;
                        main.post(() -> { progress.setMax(chosen.size()); progress.setProgress(current); label.setText("正在导入照片 " + current + " / " + chosen.size()); });
                    }
                }
                imported = Book.imported(directory.getName(), bookName, directory, pdfFile, pages);
                if (pdfFile) {
                    try (ParcelFileDescriptor descriptor = ParcelFileDescriptor.open(new File(directory, "book.pdf"), ParcelFileDescriptor.MODE_READ_ONLY);
                         PdfRenderer renderer = new PdfRenderer(descriptor)) {
                        imported.pages = renderer.getPageCount();
                    }
                } else imported.pages = chosen.size();
                JSONObject metadata = imported.toJson();
                writeAtomic(new File(directory, "book.json"), metadata.toString().getBytes("UTF-8"));
            } catch (Exception error) { errorMessage = error.getMessage(); }
            Book result = imported;
            String failure = errorMessage;
            main.post(() -> {
                dialog.dismiss();
                if (result == null) {
                    Toast.makeText(this, "导入失败：" + (failure == null ? "无法读取文件" : failure), Toast.LENGTH_LONG).show();
                    return;
                }
                books.add(result);
                saveShelf();
                openBook(result);
            });
        });
    }

    private void copyUri(Uri uri, File target) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri); OutputStream output = new FileOutputStream(target)) {
            if (input == null) throw new IOException("无法读取所选文件");
            byte[] buffer = new byte[32768];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            output.flush();
        }
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) return name;
            }
        } catch (RuntimeException ignored) { }
        return "导入课本";
    }

    private void openBook(Book book) {
        current = book;
        pageIndex = Math.max(0, Math.min(book.currentPage, Math.max(0, book.pages - 1)));
        screen = "reader";
        backButton.setVisibility(View.VISIBLE);
        settingsButton.setVisibility(View.GONE);
        headerTitle.setText(book.title);
        body.removeAllViews();
        LinearLayout controls = row();
        prevPage = button("‹ 上一页", () -> openPage(pageIndex - 1));
        nextPage = button("下一页 ›", () -> openPage(pageIndex + 1));
        controls.addView(prevPage, new LinearLayout.LayoutParams(0, dp(48), 1));
        pageCounter = text("", 13, MUTED);
        pageCounter.setGravity(Gravity.CENTER);
        pageCounter.setContentDescription("跳转到指定页");
        pageCounter.setOnClickListener(view -> jumpToPage());
        controls.addView(pageCounter, new LinearLayout.LayoutParams(dp(72), dp(48)));
        controls.addView(nextPage, new LinearLayout.LayoutParams(0, dp(48), 1));
        body.addView(controls);
        readerStatus = text("点课本上的英文听朗读", 13, MUTED);
        readerStatus.setMinHeight(dp(36));
        body.addView(readerStatus, new LinearLayout.LayoutParams(-1, -2));
        pageFrame = new FrameLayout(this);
        pageImage = new ImageView(this);
        pageImage.setAdjustViewBounds(true);
        pageImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pageFrame.addView(pageImage, new FrameLayout.LayoutParams(-1, -2));
        pageImage.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> placeHotspots());
        body.addView(pageFrame, new LinearLayout.LayoutParams(-1, -2));
        addSpace(dp(14));
        readerAction = button("识别中…", this::showRecognizedLines);
        body.addView(readerAction, new LinearLayout.LayoutParams(-1, -2));
        openPage(pageIndex);
    }

    private void openPage(int selectedPage) {
        if (current == null || selectedPage < 0 || selectedPage >= current.pageCount()) return;
        cancelPage();
        readingPage = true;
        readerAction.setEnabled(false);
        readerAction.setText("识别中…");
        readerAction.setOnClickListener(view -> showRecognizedLines());
        int id = ocrJob;
        pageTimeout = () -> {
            if (!isCurrentPage(id)) return;
            cancelPage();
            if (ocr != null) ocr.destroy();
            ocr = null;
            ocrReady = false;
            offerPageRetry("识别超时，请重试");
        };
        main.postDelayed(pageTimeout, 45000);
        recognizedLines = new JSONArray();
        speakingHotspot = null;
        pageIndex = selectedPage;
        current.currentPage = selectedPage;
        saveShelf();
        pageCounter.setText((pageIndex + 1) + " / " + current.pageCount());
        prevPage.setEnabled(pageIndex > 0);
        nextPage.setEnabled(pageIndex + 1 < current.pageCount());
        readerStatus.setText("正在打开课本页面…");
        pageFrame.removeViews(1, Math.max(0, pageFrame.getChildCount() - 1));
        pageImage.setImageDrawable(null);
        bodyScroll.scrollTo(0, 0);
        if (current.remote) {
            File image = new File(current.directory(this), pageName(pageIndex + 1));
            loadImageFile(image, pageIndex);
        } else if (current.pdf) loadPdfPage(pageIndex);
        else if (current.legacyUri()) loadLegacyImage(pageIndex);
        else {
            File image = new File(current.directory(this), pageName(pageIndex + 1));
            loadImageFile(image, pageIndex);
        }
    }

    private void jumpToPage() {
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setHint("1–" + current.pageCount());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("跳到第几页")
            .setView(input).setNegativeButton("取消", null).setPositiveButton("前往", null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int target;
            try { target = Integer.parseInt(input.getText().toString()); }
            catch (NumberFormatException ignored) { target = 0; }
            if (target < 1 || target > current.pageCount()) {
                input.setError("请输入 1 到 " + current.pageCount() + " 之间的页码");
                return;
            }
            dialog.dismiss();
            openPage(target - 1);
        });
    }

    private void cancelPage() {
        ocrJob++;
        finishPage();
        if (voice != null) voice.stop();
    }

    private void finishPage() {
        readingPage = false;
        pendingOcr = null;
        if (pageTimeout != null) main.removeCallbacks(pageTimeout);
        pageTimeout = null;
    }

    private boolean isCurrentPage(int id) {
        return id == ocrJob && readingPage && "reader".equals(screen) && !isDestroyed();
    }

    private void offerPageRetry(String message) {
        readerStatus.setText(message);
        readerAction.setText("重新识别本页");
        readerAction.setEnabled(true);
        readerAction.setOnClickListener(view -> openPage(pageIndex));
    }

    private void loadImageFile(File file, int selectedPage) {
        int id = ocrJob;
        pageWorker.execute(() -> {
            try {
                Bitmap bitmap = decodeFile(file);
                if (bitmap == null) throw new IOException("教材页面不存在或图片损坏");
                setPageBitmap(id, selectedPage, bitmap);
            } catch (Exception error) { main.post(() -> setReadError(id, error)); }
        });
    }

    private Bitmap decodeFile(File file) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1800) options.inSampleSize *= 2;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private void loadPdfPage(int selectedPage) {
        int id = ocrJob;
        Book book = current;
        pageWorker.execute(() -> {
            try (ParcelFileDescriptor descriptor = book.legacyUri()
                    ? getContentResolver().openFileDescriptor(Uri.parse(book.sources.optString(0)), "r")
                    : ParcelFileDescriptor.open(new File(book.directory(this), "book.pdf"), ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer renderer = new PdfRenderer(descriptor);
                 PdfRenderer.Page pdfPage = renderer.openPage(selectedPage)) {
                float scale = 1800f / Math.max(pdfPage.getWidth(), pdfPage.getHeight());
                Bitmap bitmap = Bitmap.createBitmap(Math.max(1, Math.round(pdfPage.getWidth() * scale)),
                    Math.max(1, Math.round(pdfPage.getHeight() * scale)), Bitmap.Config.ARGB_8888);
                bitmap.eraseColor(Color.WHITE);
                pdfPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                int pages = renderer.getPageCount();
                main.post(() -> {
                    if (!isCurrentPage(id)) return;
                    book.pages = pages;
                    pageCounter.setText((selectedPage + 1) + " / " + pages);
                    nextPage.setEnabled(selectedPage + 1 < pages);
                    saveShelf();
                });
                setPageBitmap(id, selectedPage, bitmap);
            } catch (Exception error) { main.post(() -> setReadError(id, error)); }
        });
    }

    private void loadLegacyImage(int selectedPage) {
        int id = ocrJob;
        Uri uri = Uri.parse(current.sources.optString(selectedPage));
        pageWorker.execute(() -> {
            try {
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                try (InputStream input = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(input, null, options); }
                options.inJustDecodeBounds = false;
                options.inSampleSize = 1;
                while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 1800) options.inSampleSize *= 2;
                Bitmap bitmap;
                try (InputStream input = getContentResolver().openInputStream(uri)) { bitmap = BitmapFactory.decodeStream(input, null, options); }
                if (bitmap == null) throw new IOException("照片无法打开");
                setPageBitmap(id, selectedPage, bitmap);
            } catch (Exception error) { main.post(() -> setReadError(id, error)); }
        });
    }

    private void setPageBitmap(int id, int selectedPage, Bitmap bitmap) {
        main.post(() -> {
            if (!isCurrentPage(id)) { bitmap.recycle(); return; }
            pageImage.setImageBitmap(bitmap);
            readerStatus.setText("正在识别英文…");
            runOcr(bitmap, id, selectedPage);
        });
    }

    private void runOcr(Bitmap bitmap, int id, int selectedPage) {
        if (!ocrReady) {
            readerStatus.setText("识别引擎正在启动…");
            pendingOcr = () -> runOcr(bitmap, id, selectedPage);
            if (ocr == null) createOcr();
            return;
        }
        readerStatus.setText("正在识别英文…");
        pageWorker.execute(() -> {
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 88, bytes)) throw new IOException("图片转换失败");
                String encoded = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
                main.post(() -> {
                    if (!isCurrentPage(id)) return;
                    ocr.evaluateJavascript("fragments.length=0", null);
                    for (int i = 0; i < encoded.length(); i += 32768) {
                        String part = encoded.substring(i, Math.min(i + 32768, encoded.length()));
                        ocr.evaluateJavascript("fragments.push('" + part + "')", null);
                    }
                    ocr.evaluateJavascript("scanNative(" + id + ")", null);
                });
            } catch (Exception error) { main.post(() -> setReadError(id, error)); }
        });
    }

    private void setReadError(int id, Exception error) {
        if (!isCurrentPage(id)) return;
        finishPage();
        offerPageRetry("无法处理这一页，请重试");
        android.util.Log.w("LittleFoxBooks", "Page processing failed", error);
    }

    private void onOcrResult(int id, String json, boolean failed) {
        if (!isCurrentPage(id)) return;
        finishPage();
        recognizedLines = new JSONArray();
        if (failed) { offerPageRetry("英文识别失败，请重试"); return; }
        try {
            JSONArray lines = new JSONArray(json);
            recognizedLines = lines;
            if (lines.length() == 0) { offerPageRetry("本页未识别到英文"); return; }
            readerStatus.setText("点原页上的文字朗读 · " + lines.length() + " 行英文");
            for (int i = 0; i < lines.length(); i++) {
                JSONObject item = lines.getJSONObject(i);
                String line = item.getString("text");
                RectF box = new RectF(fraction(item, "left"), fraction(item, "top"),
                    fraction(item, "right"), fraction(item, "bottom"));
                if (box.isEmpty()) continue;
                View hotspot = new View(this);
                hotspot.setTag(box);
                hotspot.setContentDescription(line);
                hotspot.setFocusable(true);
                hotspot.setBackground(shape(Color.TRANSPARENT, 4));
                hotspot.setOnClickListener(view -> speak(line, hotspot));
                pageFrame.addView(hotspot, new FrameLayout.LayoutParams(0, 0));
            }
            placeHotspots();
            readerAction.setText("查看识别结果");
            readerAction.setEnabled(true);
        } catch (Exception error) { offerPageRetry("识别结果无法显示，请重试"); }
    }

    private void placeHotspots() {
        if (pageImage == null || pageImage.getDrawable() == null || pageImage.getWidth() == 0) return;
        RectF image = new RectF(pageImage.getDrawable().getBounds());
        pageImage.getImageMatrix().mapRect(image);
        for (int i = 1; i < pageFrame.getChildCount(); i++) {
            View hotspot = pageFrame.getChildAt(i);
            RectF box = (RectF) hotspot.getTag();
            int left = Math.round(image.left + box.left * image.width());
            int top = Math.round(image.top + box.top * image.height());
            int right = Math.round(image.left + box.right * image.width());
            int bottom = Math.round(image.top + box.bottom * image.height());
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(Math.max(1, right - left), Math.max(1, bottom - top));
            params.leftMargin = left;
            params.topMargin = top;
            hotspot.setLayoutParams(params);
        }
    }

    private void speak(String line, View hotspot) {
        if (speakingHotspot != null) speakingHotspot.setBackground(shape(Color.TRANSPARENT, 4));
        speakingHotspot = hotspot;
        hotspot.setBackground(shape(0x66F6BF43, 4));
        if (!voiceReady || voice.speak(line, TextToSpeech.QUEUE_FLUSH, null, "book-line") == TextToSpeech.ERROR) {
            showVoiceError();
        }
    }

    private void showVoiceError() {
        Toast.makeText(this, "英文朗读失败，请检查系统文字转语音设置", Toast.LENGTH_LONG).show();
    }

    private void showRecognizedLines() {
        if (recognizedLines.length() == 0) {
            Toast.makeText(this, "当前页没有识别到英文", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] lines = new String[recognizedLines.length()];
        for (int i = 0; i < lines.length; i++) lines[i] = recognizedLines.optJSONObject(i).optString("text");
        new AlertDialog.Builder(this).setTitle("本页识别结果").setItems(lines, (dialog, which) -> {
            View target = null;
            for (int i = 1; i < pageFrame.getChildCount(); i++) {
                View candidate = pageFrame.getChildAt(i);
                if (lines[which].equals(candidate.getContentDescription())) { target = candidate; break; }
            }
            if (target != null) speak(lines[which], target);
            else if (voiceReady) voice.speak(lines[which], TextToSpeech.QUEUE_FLUSH, null, "book-line");
        }).show();
    }

    private static float fraction(JSONObject item, String key) throws JSONException {
        return (float) Math.max(0, Math.min(1, item.getDouble(key)));
    }

    private void createOcr() {
        ocr = new WebView(this);
        WebSettings settings = ocr.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setBlockNetworkLoads(true);
        ocr.addJavascriptInterface(new Object() {
            @JavascriptInterface public void result(int id, String data, boolean failed) {
                main.post(() -> onOcrResult(id, data, failed));
            }
        }, "NativeOcr");
        ocr.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) { return true; }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String path = request.getUrl().toString();
                for (String name : new String[]{"native-ocr.html", "native-ocr.js", "reader.js", "engine.js", "tesseract.min.js"}) {
                    if (!path.equals(OCR_URL.substring(0, OCR_URL.lastIndexOf('/') + 1) + name)) continue;
                    try { return new WebResourceResponse(name.endsWith(".js") ? "application/javascript" : "text/html", "UTF-8", getAssets().open(name)); }
                    catch (IOException ignored) { break; }
                }
                return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
            }
            @Override public void onPageFinished(WebView view, String url) {
                if (view != ocr || !OCR_URL.equals(url)) return;
                ocrReady = true;
                Runnable task = pendingOcr;
                pendingOcr = null;
                if (task != null) task.run();
            }
        });
        ocr.loadUrl(OCR_URL);
    }

    private void addSpace(int height) { body.addView(new View(this), new LinearLayout.LayoutParams(1, height)); }

    @Override public void onBackPressed() {
        if ("reader".equals(screen)) showShelf();
        else if ("catalog".equals(screen)) showShelf();
        else super.onBackPressed();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && updater != null) updater.showPendingOffer();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (updater != null) updater.save(state);
    }

    @Override protected void onStop() {
        if (voice != null) voice.stop();
        super.onStop();
    }

    @Override protected void onDestroy() {
        cancelDownload = true;
        worker.shutdownNow();
        pageWorker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if (updater != null) updater.destroy();
        if (voice != null) { voice.stop(); voice.shutdown(); }
        if (ocr != null) ocr.destroy();
        super.onDestroy();
    }

    private static final class Book {
        String id, title, grade, term, publisher, pageBase, kind, edition = "";
        int pages, currentPage;
        boolean pdf, remote;
        JSONArray sources;

        Book() { }

        static Book online(JSONObject json, String base, int count) {
            Book book = new Book();
            book.id = json.optString("id");
            book.title = json.optString("t", "英语教材");
            book.grade = json.optString("nj");
            book.term = json.optString("cc");
            book.publisher = json.optString("bb");
            book.pageBase = base;
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("/zh-CN/(\\d{13})/").matcher(base);
            if (matcher.find()) {
                long timestamp = Long.parseLong(matcher.group(1));
                book.edition = new java.text.SimpleDateFormat("yyyy-MM", Locale.US).format(new java.util.Date(timestamp));
            }
            book.pages = count;
            book.kind = "online";
            book.remote = true;
            return book;
        }

        static Book imported(String id, String name, File directory, boolean pdf, JSONArray pages) {
            Book book = new Book();
            book.id = id;
            book.title = name;
            book.pageBase = "";
            book.pages = pages.length();
            book.kind = "import";
            book.pdf = pdf;
            book.sources = pages;
            return book;
        }

        Book(JSONObject json) {
            id = json.optString("id");
            title = json.optString("title", "导入课本");
            grade = json.optString("grade");
            term = json.optString("term");
            publisher = json.optString("publisher");
            edition = json.optString("edition");
            pageBase = json.optString("pageBase");
            pages = json.optInt("pages", 1);
            currentPage = json.optInt("currentPage", json.optInt("page", 0));
            kind = json.optString("kind", "import");
            pdf = json.optBoolean("pdf");
            remote = "online".equals(kind);
            sources = json.optJSONArray("sources");
        }

        boolean legacyUri() {
            return sources != null && sources.length() > 0 && sources.optString(0).startsWith("content://");
        }

        JSONObject toJson() {
            JSONObject json = new JSONObject();
            try {
                json.put("id", id); json.put("title", title); json.put("grade", grade);
                json.put("term", term); json.put("publisher", publisher); json.put("edition", edition); json.put("pageBase", pageBase);
                json.put("pages", pages); json.put("currentPage", currentPage); json.put("kind", kind);
                json.put("pdf", pdf); if (sources != null) json.put("sources", sources);
            } catch (JSONException ignored) { }
            return json;
        }

        String subtitle() {
            if (remote) return publisher + " · " + grade + term + (edition.isEmpty() ? "" : " · " + edition) + " · 已保存到本机";
            return pdf ? "PDF · 离线可用" : "照片 · " + pages + " 页 · 离线可用";
        }

        String estimatedSize() { return pages + " 页 · 下载后可离线点读"; }

        int pageCount() { return remote || !pdf ? pages : pages; }

        File directory(BookLibraryActivity activity) { return new File(activity.getFilesDir(), "books/" + id); }
    }
}
