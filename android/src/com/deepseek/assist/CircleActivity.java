package com.deepseek.assist;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Lets the user lasso part of the screen and ask Gemini about it. */
public class CircleActivity extends Activity {
    private static Bitmap pending;

    public static void start(Context context, Bitmap bitmap) {
        pending = bitmap;
        Intent intent = new Intent(context, CircleActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    private Bitmap screenshot;
    private Bitmap cropped;
    private LassoView lasso;
    private LinearLayout panel;
    private TextView result;
    private EditText question;
    private FrameLayout.LayoutParams panelLp;
    private LoadingRingDrawable loadingRing;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        screenshot = pending;
        pending = null;
        if (screenshot == null) {
            finish();
            return;
        }

        requestHighRefresh();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0D12);

        ImageView image = new ImageView(this);
        image.setImageBitmap(screenshot);
        image.setScaleType(ImageView.ScaleType.FIT_XY);
        root.addView(image, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScreenGlowView glow = new ScreenGlowView(this);
        root.addView(glow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        lasso = new LassoView(this);
        lasso.setListener(this::onSelected);
        root.addView(lasso, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView hint = new TextView(this);
        hint.setText("Circle or swipe over what you want to ask about");
        hint.setTextColor(0xFFE7EAF3);
        hint.setTextSize(14);
        hint.setGravity(Gravity.CENTER);
        hint.setBackground(Ui.round(0xAA14161C, dp(18)));
        hint.setPadding(dp(16), dp(10), dp(16), dp(10));
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        hintLp.topMargin = dp(24);
        root.addView(hint, hintLp);

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        loadingRing = new LoadingRingDrawable(dp(22));
        panel.setBackground(new LayerDrawable(new Drawable[]{
                Ui.round(0xFF14161C, dp(22)), loadingRing}));
        panel.setPadding(dp(16), dp(14), dp(16), dp(14));
        panel.setVisibility(View.GONE);

        result = new TextView(this);
        result.setTextColor(0xFFF2F4F8);
        result.setTextSize(15);
        result.setLineSpacing(dp(3), 1f);
        ScrollView scroll = new MaxHeightScrollView(this, dp(220));
        scroll.addView(result);
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        question = new EditText(this);
        question.setHint("Ask about this…");
        question.setHintTextColor(0xFF8A91A0);
        question.setTextColor(0xFFF2F4F8);
        question.setTextSize(15);
        question.setSingleLine(true);
        question.setInputType(InputType.TYPE_CLASS_TEXT);
        question.setImeOptions(EditorInfo.IME_ACTION_SEND);
        question.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                askQuestion();
                return true;
            }
            return false;
        });
        question.setBackground(Ui.round(0xFF1E222B, dp(18)));
        question.setPadding(dp(14), dp(4), dp(14), dp(4));
        LinearLayout.LayoutParams questionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        questionLp.topMargin = dp(10);
        panel.addView(question, questionLp);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, dp(10), 0, 0);

        TextView close = Ui.chip(this, "Close", 0xFFD7DCE5, 0xFF2A2F3A);
        close.setOnClickListener(v -> finish());
        buttons.addView(close);

        ImageButton mic = new ImageButton(this);
        mic.setImageResource(R.drawable.ic_mic);
        mic.setBackground(Ui.round(0xFF2A2F3A, dp(20)));
        mic.setColorFilter(Color.WHITE);
        mic.setPadding(dp(10), dp(10), dp(10), dp(10));
        mic.setContentDescription("Ask by voice");
        mic.setOnClickListener(v -> startVoiceQuestion());
        LinearLayout.LayoutParams micLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        micLp.rightMargin = dp(10);
        buttons.addView(mic, micLp);

        // Google Lens: free visual search (the engine behind Google's own Circle to Search).
        TextView lens = Ui.chip(this, "Lens", 0xFFD7DCE5, 0xFF2A2F3A);
        lens.setOnClickListener(v -> openInLens());
        LinearLayout.LayoutParams lensLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lensLp.rightMargin = dp(10);
        buttons.addView(lens, lensLp);

        TextView ask = Ui.chip(this, "Ask", Color.WHITE, Ui.BRAND);
        LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        askLp.leftMargin = dp(10);
        ask.setOnClickListener(v -> askQuestion());
        buttons.addView(ask, askLp);

        panel.addView(buttons);

        panelLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panelLp.gravity = Gravity.BOTTOM;
        panelLp.setMargins(dp(12), dp(12), dp(12), dp(12));
        root.addView(panel, panelLp);

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = dp(12);
            if (Build.VERSION.SDK_INT >= 30) {
                bottom += Math.max(
                        insets.getInsets(WindowInsets.Type.ime()).bottom,
                        insets.getInsets(WindowInsets.Type.navigationBars()).bottom);
            }
            panelLp.bottomMargin = bottom;
            panel.setLayoutParams(panelLp);
            return insets;
        });
        root.requestApplyInsets();

        setContentView(root);
    }

    private void requestHighRefresh() {
        try {
            Window window = getWindow();
            WindowManager.LayoutParams params = window.getAttributes();
            Display display = Build.VERSION.SDK_INT >= 30
                    ? getDisplay() : getWindowManager().getDefaultDisplay();
            if (display != null) {
                Display.Mode best = null;
                for (Display.Mode mode : display.getSupportedModes()) {
                    if (best == null || mode.getRefreshRate() > best.getRefreshRate()) {
                        best = mode;
                    }
                }
                if (best != null && best.getRefreshRate() > 60f) {
                    params.preferredDisplayModeId = best.getModeId();
                    params.preferredRefreshRate = best.getRefreshRate();
                    window.setAttributes(params);
                }
            }
            try {
                java.lang.reflect.Method setFrameRate = Window.class.getMethod(
                        "setFrameRate", float.class, int.class);
                setFrameRate.invoke(window, 120f, 1);
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    private void onSelected(RectF bounds) {
        if (screenshot == null || lasso.getWidth() == 0) return;
        float scaleX = screenshot.getWidth() / (float) lasso.getWidth();
        float scaleY = screenshot.getHeight() / (float) lasso.getHeight();
        int left = Math.max(0, Math.round(bounds.left * scaleX) - dp(6));
        int top = Math.max(0, Math.round(bounds.top * scaleY) - dp(6));
        int right = Math.min(screenshot.getWidth(), Math.round(bounds.right * scaleX) + dp(6));
        int bottom = Math.min(screenshot.getHeight(), Math.round(bounds.bottom * scaleY) + dp(6));
        int width = right - left;
        int height = bottom - top;
        if (width < dp(16) || height < dp(16)) return;
        cropped = Bitmap.createBitmap(screenshot, left, top, width, height);
        panel.setVisibility(View.VISIBLE);
        // Like Gemini's Circle to Search: nothing is sent until the user asks something.
        setLoading(false);
        result.setText("Ask anything about what you circled, or tap Lens to search it.");
        // Keyboard stays hidden until the user taps the box (they may ask by voice instead).
    }

    private void askQuestion() {
        if (cropped == null) return;
        String text = question.getText().toString().trim();
        if (text.isEmpty()) return;
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(question.getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
        question.setText("");
        result.setText("Thinking…");
        setLoading(true);
        VisionClient.ask(this, cropped, text, answer ->
                runOnUiThread(() -> {
                    setLoading(false);
                    result.setText(answer);
                }));
    }

    /** Hands the circled area to Google Lens (no key, no quota). */
    private void openInLens() {
        if (cropped == null) return;
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "share");
            dir.mkdirs();
            java.io.File file = new java.io.File(dir, "selection.jpg");
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                cropped.compress(Bitmap.CompressFormat.JPEG, 92, out);
            }
            android.net.Uri uri = CropProvider.uriFor(file);
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType("image/jpeg")
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            send.setClipData(android.content.ClipData.newRawUri("selection", uri));
            String typed = question == null ? "" : question.getText().toString().trim();
            if (!typed.isEmpty()) {
                // Lens multisearch: the typed words go with the image.
                send.putExtra(Intent.EXTRA_TEXT, typed);
                try {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("question", typed));
                } catch (Throwable ignored) {
                }
                android.util.Log.i("Lens", "sharing selection with text: " + typed);
                if (!PlaybackService.fillLensWhenOpen(typed)) {
                    Toast.makeText(this, "Question copied — paste it into Lens", Toast.LENGTH_LONG).show();
                }
            }
            if (typed.isEmpty()) {
                StatusToast.done(this, "Opening Google Lens");
            } else {
                StatusToast.working(this, "Opening Google Lens to search \"" + typed + "\"…");
            }
            String[][] targets = {
                    {"com.google.android.googlequicksearchbox",
                            "com.google.android.apps.search.lens.LensShareEntryPointActivity"},
                    {"com.google.ar.lens", null}};
            for (String[] t : targets) {
                Intent i = new Intent(send);
                if (t[1] != null) i.setClassName(t[0], t[1]); else i.setPackage(t[0]);
                if (i.resolveActivity(getPackageManager()) != null) {
                    startActivity(i);
                    finish();
                    return;
                }
            }
            startActivity(Intent.createChooser(send, "Search with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        } catch (Throwable t) {
            Toast.makeText(this, "Couldn't open Lens: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void setLoading(boolean loading) {
        if (loadingRing != null) loadingRing.setActive(loading);
    }

    private void startVoiceQuestion() {
        try {
            Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask about the selection");
            startActivityForResult(intent, 501);
        } catch (Throwable t) {
            Toast.makeText(this, "No speech recognition available", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 501 && resultCode == RESULT_OK && data != null) {
            java.util.ArrayList<String> results =
                    data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results != null && !results.isEmpty()) {
                question.setText(results.get(0));
                askQuestion();
            }
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Draws the selection path over the screenshot. */
    static class MaxHeightScrollView extends ScrollView {
        private final int maxHeight;

        MaxHeightScrollView(Context context, int maxHeight) {
            super(context);
            this.maxHeight = maxHeight;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            int measured = getMeasuredHeight();
            if (measured > maxHeight) {
                setMeasuredDimension(getMeasuredWidth(), maxHeight);
            }
        }
    }

    static class LassoView extends View {
        interface Listener {
            void onSelected(RectF bounds);
        }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final List<PointF> points = new ArrayList<>();
        private float lastX;
        private float lastY;
        private float firstX;
        private float firstY;
        private Listener listener;

        LassoView(Context context) {
            super(context);
            paint.setColor(0xFFFFFFFF);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5 * context.getResources().getDisplayMetrics().density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setShadowLayer(0, 0, 0, 0);
        }

        void setListener(Listener value) {
            listener = value;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            float x = event.getX();
            float y = event.getY();
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    requestUnbufferedDispatch(event);
                    path.reset();
                    points.clear();
                    path.moveTo(x, y);
                    lastX = firstX = x;
                    lastY = firstY = y;
                    points.add(new PointF(x, y));
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float midX = (lastX + x) / 2f;
                    float midY = (lastY + y) / 2f;
                    path.quadTo(lastX, lastY, midX, midY);
                    lastX = x;
                    lastY = y;
                    points.add(new PointF(x, y));
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    path.lineTo(x, y);
                    RectF bounds = new RectF();
                    path.computeBounds(bounds, true);
                    float diagonal = (float) Math.hypot(bounds.width(), bounds.height());
                    float closeDistance = (float) Math.hypot(x - firstX, y - firstY);
                    boolean loop = points.size() > 6
                            && closeDistance < Math.max(40f, diagonal * 0.35f);
                    if (loop) {
                        path.reset();
                        path.addOval(bounds, Path.Direction.CW);
                    }
                    invalidate();
                    if (listener != null && bounds.width() > 20 && bounds.height() > 20) {
                        listener.onSelected(bounds);
                    }
                    return true;
                default:
                    return super.onTouchEvent(event);
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            paint.setShader(new LinearGradient(0, 0, Math.max(1, w), Math.max(1, h),
                    0xFF60A5FA, 0xFFA78BFA, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            Paint soft = new Paint(paint);
            soft.setStrokeWidth(14 * getResources().getDisplayMetrics().density);
            soft.setAlpha(60);
            canvas.drawPath(path, soft);
            canvas.drawPath(path, paint);
        }
    }
}
