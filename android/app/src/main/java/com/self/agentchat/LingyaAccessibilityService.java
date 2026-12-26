package com.self.agentchat;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;

public class LingyaAccessibilityService extends AccessibilityService {
    public static volatile LingyaAccessibilityService instance;
    public static volatile boolean paused = false;
    private View overlayView;
    private WindowManager overlayWm;
    private TextView ballView;
    private GradientDrawable ballBg;
    // 当前页悬浮语音框（不是 Activity，不切任务、不带出灵芽主界面）
    private View voiceView;
    private WindowManager voiceWm;
    private EditText voiceEdit;
    private TextView voiceTitle;
    private boolean voiceDirect = false;
    private boolean voiceDelivered = false;
    // 当前页悬浮回复/工具状态卡片
    private View chatView;
    private WindowManager chatWm;
    private TextView chatText;
    private TextView chatTitle;
    private long controlScanStart;
    private int controlScanNodes;
    private final Handler voiceHandler = new Handler(Looper.getMainLooper());
    private final Runnable voiceAutoSend = new Runnable() {
        @Override public void run() {
            if (!voiceDirect || voiceDelivered || voiceEdit == null) return;
            String t = voiceEdit.getText() == null ? "" : voiceEdit.getText().toString().trim();
            if (!t.isEmpty()) deliverVoice(t);
        }
    };

    // 银行、支付、验证器、主流密码管理器：不读屏、不点击、不滑动。
    private static final String[] BLOCKED_PACKAGES = {
        "com.eg.android.AlipayGphone", "com.unionpay", "com.icbc", "com.chinamworld.main",
        "com.chinamworld.bocmbci", "com.ccb", "com.bankcomm", "com.cmbchina",
        "com.android.bankabc", "com.psbc", "com.spdb.mobilebank.per",
        "com.google.android.apps.authenticator2", "com.microsoft.authenticator",
        "com.x8bit.bitwarden", "com.onepassword.android", "com.lastpass.ilockclient"
    };

    @Override
    protected void onServiceConnected() { super.onServiceConnected(); instance = this; }

    @Override
    public void onDestroy() { hideChatOverlay(); hideVoicePanel(); hideOverlay(); if (instance == this) instance = null; super.onDestroy(); }

    public static boolean overlayVisible() { return instance != null && instance.overlayView != null; }

    public void showOverlay() {
        if (overlayView != null) return;
        try {
            overlayWm = (WindowManager) getSystemService(WINDOW_SERVICE);
            final float density = getResources().getDisplayMetrics().density;
            ballBg = new GradientDrawable();
            ballBg.setShape(GradientDrawable.OVAL);
            ballBg.setColor(paused ? 0xFFF85149 : 0xFF1F6B4A);
            ballView = new TextView(this);
            ballView.setText(paused ? "停" : "芽");
            ballView.setTextColor(Color.WHITE);
            ballView.setTextSize(15);
            ballView.setGravity(Gravity.CENTER);
            ballView.setBackground(ballBg);
            int size = (int) (48 * density);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            lp.x = (int) (10 * density);
            // 单击/长按打开语音；双击是隐藏急停，不再放可见菜单。
            final GestureDetector gesture = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                    toggleVoicePanel();
                    auditGesture(voiceView != null ? "单击打开语音" : "单击收起语音");
                    return true;
                }
                @Override public void onLongPress(MotionEvent e) {
                    showVoicePanel();
                    auditGesture("长按打开语音");
                }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    toggleEmergencyStop();
                    return true;
                }
            });
            ballView.setOnTouchListener(new View.OnTouchListener() {
                @Override public boolean onTouch(View v, MotionEvent event) { return gesture.onTouchEvent(event); }
            });
            overlayWm.addView(ballView, lp);
            overlayView = ballView;
        } catch (Exception e) { }
    }

    public void hideOverlay() {
        try {
            if (overlayView != null && overlayWm != null) overlayWm.removeView(overlayView);
        } catch (Exception e) { }
        overlayView = null;
        ballView = null;
        ballBg = null;
    }

    private void refreshBall() {
        if (ballView == null || ballBg == null) return;
        ballView.setText(paused ? "停" : "芽");
        ballBg.setColor(paused ? 0xFFF85149 : 0xFF1F6B4A);
    }

    /** 用户手势与 AI 工具审计分开存放，避免把用户操作误当成 AI 自己做的。 */
    private void auditGesture(String action) {
        try {
            SharedPreferences p = getSharedPreferences("lingya_prefs", MODE_PRIVATE);
            String old = p.getString("gestureAudit", "");
            String line = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault())
                .format(new java.util.Date()) + " " + action;
            String next = line + "\n" + old;
            if (next.length() > 4000) next = next.substring(0, 4000);
            p.edit().putString("gestureAudit", next).apply();
        } catch (Exception e) { }
    }

    public static String gestureAudit() {
        if (instance == null) return "";
        return instance.getSharedPreferences("lingya_prefs", MODE_PRIVATE).getString("gestureAudit", "");
    }

    private void toggleEmergencyStop() {
        paused = !paused;
        refreshBall();
        if (paused) { hideVoicePanel(); hideChatOverlay(); }
        auditGesture(paused ? "双击急停" : "双击恢复");
        toast(paused ? "已停止手机操作；再双击小球恢复" : "已恢复手机操作");
    }

    private void takeScreenshotNow() {
        if (Build.VERSION.SDK_INT < 30) {
            Toast.makeText(this, "系统版本不支持一键截屏", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new AccessibilityService.TakeScreenshotCallback() {
                @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    try {
                        Bitmap bmp = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                        if (bmp != null) {
                            Bitmap copy = bmp.copy(Bitmap.Config.ARGB_8888, false);
                            if (copy != null) saveScreenshot(copy);
                        }
                    } catch (Exception e) {
                        Toast.makeText(LingyaAccessibilityService.this, "截屏失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
                    } finally {
                        try { if (result.getHardwareBuffer() != null) result.getHardwareBuffer().close(); } catch (Exception e) { }
                    }
                }
                @Override public void onFailure(int errorCode) {
                    Toast.makeText(LingyaAccessibilityService.this, "截屏失败（错误 " + errorCode + "）", Toast.LENGTH_SHORT).show();
                }
            });
        } catch (Exception e) {
            Toast.makeText(this, "截屏失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void saveScreenshot(Bitmap bmp) {
        OutputStream os = null;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "LingYa_" + System.currentTimeMillis() + ".png");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/LingYa");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) { Toast.makeText(this, "截屏保存失败", Toast.LENGTH_SHORT).show(); return; }
            os = getContentResolver().openOutputStream(uri);
            if (os == null) { Toast.makeText(this, "截屏保存失败", Toast.LENGTH_SHORT).show(); return; }
            bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
            Toast.makeText(this, "已截屏：相册 Pictures/LingYa", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "截屏保存失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        } finally {
            try { if (os != null) os.close(); } catch (Exception e) { }
            try { bmp.recycle(); } catch (Exception e) { }
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        Toast.makeText(this, s == null ? "" : s, Toast.LENGTH_SHORT).show();
    }

    public interface OcrCallback { void onResult(String text); }
    public interface ShotCallback { void onResult(String image, String error); }

    /** 无障碍静态截屏，压成 JPEG data URI 给视觉模型；截图时临时隐藏灵芽自己的悬浮球和卡片。 */
    public void captureScreenshotData(final ShotCallback cb) {
        if (Build.VERSION.SDK_INT < 30) { cb.onResult(null, "系统版本不支持一键截屏"); return; }
        final boolean ballWas = overlayView != null;
        try {
            hideVoicePanel();
            hideChatOverlay();
            if (ballWas) hideOverlay();
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new AccessibilityService.TakeScreenshotCallback() {
                @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    Bitmap copy = null;
                    try {
                        Bitmap bmp = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                        if (bmp != null) copy = bmp.copy(Bitmap.Config.ARGB_8888, false);
                    } catch (Exception e) { copy = null; }
                    finally {
                        try { if (result.getHardwareBuffer() != null) result.getHardwareBuffer().close(); } catch (Exception e) { }
                    }
                    if (copy == null) {
                        if (ballWas) showOverlay();
                        cb.onResult(null, "截屏失败");
                        return;
                    }
                    final Bitmap source = copy;
                    new Thread(new Runnable() {
                        @Override public void run() {
                            String image = null;
                            String err = null;
                            Bitmap b = source;
                            try {
                                int w = b.getWidth(), h = b.getHeight();
                                int max = 1280;
                                if (w > max || h > max) {
                                    float scale = Math.min((float) max / w, (float) max / h);
                                    Bitmap scaled = Bitmap.createScaledBitmap(b, Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)), true);
                                    b.recycle();
                                    b = scaled;
                                }
                                ByteArrayOutputStream out = new ByteArrayOutputStream();
                                b.compress(Bitmap.CompressFormat.JPEG, 82, out);
                                image = "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                            } catch (Exception e) {
                                err = e.getMessage();
                            } finally {
                                try { b.recycle(); } catch (Exception e) { }
                            }
                            final String fImage = image;
                            final String fErr = err;
                            new Handler(Looper.getMainLooper()).post(new Runnable() {
                                @Override public void run() {
                                    if (ballWas) showOverlay();
                                    cb.onResult(fImage, fErr);
                                }
                            });
                        }
                    }).start();
                }
                @Override public void onFailure(int errorCode) {
                    if (ballWas) showOverlay();
                    cb.onResult(null, "截屏失败（" + errorCode + "）");
                }
            });
        } catch (Exception e) {
            if (ballWas) showOverlay();
            cb.onResult(null, e.getMessage());
        }
    }

    public static String tapAt(int x, int y) {
        String err = check(); if (err != null) return err;
        String b = instance.blockedMsg(); if (b != null) return b;
        return instance.tap(x, y) ? "OK: 已点按 (" + x + "," + y + ")" : "ERR: 点按失败";
    }

    public static String longPressAt(int x, int y, int ms) {
        String err = check(); if (err != null) return err;
        String b = instance.blockedMsg(); if (b != null) return b;
        if (Build.VERSION.SDK_INT < 24) return "ERR: 系统版本不支持手势";
        try {
            int dur = ms <= 0 ? 800 : Math.min(ms, 3000);
            Path p = new Path(); p.moveTo(x, y);
            GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p, 0, dur);
            GestureDescription g = new GestureDescription.Builder().addStroke(s).build();
            return instance.dispatchGesture(g, null, null) ? "OK: 已长按 " + dur + "ms" : "ERR: 长按失败";
        } catch (Exception e) { return "ERR: " + e.getMessage(); }
    }

    public static String inputText(String text) {
        String err = check(); if (err != null) return err;
        String b = instance.blockedMsg(); if (b != null) return b;
        if (TextUtils.isEmpty(text)) return "ERR: 缺少要输入的文字";
        try {
            AccessibilityNodeInfo root = instance.getRootInActiveWindow();
            if (root == null) return "ERR: 读不到当前屏幕";
            AccessibilityNodeInfo target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target == null || !target.isEditable()) target = instance.findEditable(root, 0);
            if (target == null) return "ERR: 没找到输入框，请先点一下输入框";
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) ? "OK: 已输入文字" : "ERR: 输入失败";
        } catch (Exception e) { return "ERR: " + e.getMessage(); }
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 25) return null;
        try {
            if (node.isVisibleToUser() && node.isEditable() && !node.isPassword()) return node;
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) {
                AccessibilityNodeInfo r = findEditable(node.getChild(i), depth + 1);
                if (r != null) return r;
            }
        } catch (Exception e) { }
        return null;
    }

    public static String dumpControls() {
        String err = check(); if (err != null) return err;
        String b = instance.blockedMsg(); if (b != null) return b;
        try {
            AccessibilityNodeInfo root = instance.getRootInActiveWindow();
            if (root == null) return "ERR: 读不到当前屏幕";
            StringBuilder sb = new StringBuilder();
            instance.controlScanStart = System.currentTimeMillis();
            instance.controlScanNodes = 0;
            instance.collectControls(root, sb, 0);
            String out = sb.toString().trim();
            if (out.length() == 0) return "ERR: 当前屏幕没有可操作控件";
            if (out.length() > 5000) out = out.substring(0, 5000);
            return "OK: 控件列表（当前 App=" + currentPackage() + "）\n" + out;
        } catch (Exception e) { return "ERR: " + e.getMessage(); }
    }

    private void collectControls(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 25 || sb.length() > 5000) return;
        if (controlScanNodes > 400 || System.currentTimeMillis() - controlScanStart > 800) return;
        controlScanNodes++;
        try {
            if (node.isVisibleToUser() && !node.isPassword()) {
                boolean op = node.isClickable() || node.isLongClickable() || node.isEditable() || node.isScrollable();
                if (op) {
                    CharSequence t = node.getText();
                    CharSequence d = node.getContentDescription();
                    String label = !TextUtils.isEmpty(t) ? t.toString() : (!TextUtils.isEmpty(d) ? d.toString() : "");
                    label = label.replace('\n', ' ').trim();
                    if (label.length() > 80) label = label.substring(0, 80);
                    Rect r = new Rect(); node.getBoundsInScreen(r);
                    if (r.width() > 0 && r.height() > 0) {
                        sb.append('[').append(label.isEmpty() ? "(无文字)" : label).append("] ");
                        sb.append(node.isEditable() ? "输入 " : (node.isScrollable() ? "滚动 " : ""));
                        sb.append("(").append(r.left).append(',').append(r.top).append('-').append(r.right).append(',').append(r.bottom).append(')');
                        sb.append(" 中心=(").append(r.centerX()).append(',').append(r.centerY()).append(")\n");
                    }
                }
            }
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) collectControls(node.getChild(i), sb, depth + 1);
        } catch (Exception e) { }
    }

    /** 无障碍静态截屏 + 本地中文 OCR，不接 MediaProjection、不花钱。 */
    public void ocrCurrentScreen(final OcrCallback cb) {
        if (Build.VERSION.SDK_INT < 30) { cb.onResult("ERR: 系统版本不支持一键截屏"); return; }
        final boolean ballWas = overlayView != null;
        try {
            hideVoicePanel();
            hideChatOverlay();
            if (ballWas) hideOverlay();
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new AccessibilityService.TakeScreenshotCallback() {
                @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    Bitmap copy = null;
                    try {
                        Bitmap bmp = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                        if (bmp != null) copy = bmp.copy(Bitmap.Config.ARGB_8888, false);
                    } catch (Exception e) {
                        copy = null;
                    } finally {
                        try { if (result.getHardwareBuffer() != null) result.getHardwareBuffer().close(); } catch (Exception e) { }
                    }
                    if (copy == null) {
                        if (ballWas) showOverlay();
                        cb.onResult("ERR: 截屏失败");
                        return;
                    }
                    try {
                        final Bitmap image = copy;
                        final TextRecognizer rec = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
                        rec.process(InputImage.fromBitmap(image, 0))
                            .addOnSuccessListener(new com.google.android.gms.tasks.OnSuccessListener<com.google.mlkit.vision.text.Text>() {
                                @Override public void onSuccess(com.google.mlkit.vision.text.Text text) {
                                    String out = text == null ? "" : text.getText();
                                    if (out == null) out = "";
                                    out = out.trim();
                                    if (out.length() > 5000) out = out.substring(0, 5000);
                                    if (ballWas) showOverlay();
                                    cb.onResult(out.isEmpty() ? "ERR: 没识别到文字" : ("OK: 本地 OCR\n" + out));
                                    try { rec.close(); } catch (Exception e) { }
                                    try { image.recycle(); } catch (Exception e) { }
                                }
                            })
                            .addOnFailureListener(new com.google.android.gms.tasks.OnFailureListener() {
                                @Override public void onFailure(Exception e) {
                                    if (ballWas) showOverlay();
                                    cb.onResult("ERR: OCR 失败：" + e.getMessage());
                                    try { rec.close(); } catch (Exception ex) { }
                                    try { image.recycle(); } catch (Exception ex) { }
                                }
                            });
                    } catch (Exception e) {
                        if (ballWas) showOverlay();
                        try { copy.recycle(); } catch (Exception ex) { }
                        cb.onResult("ERR: OCR 失败：" + e.getMessage());
                    }
                }
                @Override public void onFailure(int errorCode) {
                    if (ballWas) showOverlay();
                    cb.onResult("ERR: 截屏失败（" + errorCode + "）");
                }
            });
        } catch (Exception e) {
            if (ballWas) showOverlay();
            cb.onResult("ERR: OCR 失败：" + e.getMessage());
        }
    }

    public boolean voicePanelVisible() { return voiceView != null; }

    public void toggleVoicePanel() {
        if (voiceView != null) hideVoicePanel(); else showVoicePanel();
    }

    /** 在当前页面上直接显示语音框，不启动 Activity、不切任务。 */
    public void showVoicePanel() {
        if (voiceView != null) {
            if (voiceEdit != null) { voiceEdit.requestFocus(); showVoiceKeyboard(); }
            return;
        }
        try {
            hideChatOverlay();
            voiceWm = (WindowManager) getSystemService(WINDOW_SERVICE);
            voiceDirect = "direct".equals(getSharedPreferences("lingya_prefs", MODE_PRIVATE).getString("voiceMode", "edit"));
            voiceDelivered = false;

            FrameLayout root = new FrameLayout(this);
            root.setPadding(dp(12), 0, dp(12), 0);

            LinearLayout panel = new LinearLayout(this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(18), dp(14), dp(18), dp(14));
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(18));
            bg.setColor(0xFF171B24);
            panel.setBackground(bg);

            voiceTitle = new TextView(this);
            voiceTitle.setText(voiceDirect ? "语音输入（识别后自动发送）" : "语音输入（识别后可修改再发）");
            voiceTitle.setTextColor(0xFFE9E9EF);
            voiceTitle.setTextSize(16);
            panel.addView(voiceTitle);

            TextView hint = new TextView(this);
            hint.setText("点下方键盘上的麦克风图标说话（搜狗/讯飞键盘都可以）；识别出的文字会填到下面。");
            hint.setTextColor(0xFF8B90A0);
            hint.setTextSize(13);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(4);
            panel.addView(hint, hlp);

            voiceEdit = new EditText(this);
            voiceEdit.setHint("在这里说话/修改文字…");
            voiceEdit.setHintTextColor(0xFF8B90A0);
            voiceEdit.setTextColor(0xFFFFFFFF);
            voiceEdit.setTextSize(16);
            voiceEdit.setBackgroundColor(0xFF212836);
            voiceEdit.setPadding(dp(10), dp(10), dp(10), dp(10));
            LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            elp.topMargin = dp(10);
            panel.addView(voiceEdit, elp);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.END);
            row.setPadding(0, dp(10), 0, 0);
            Button cancelBtn = makeVoiceButton("取消", 0xFF2A3040, 0xFFE9E9EF);
            Button imeBtn = makeVoiceButton("切换输入法", 0xFF2A3040, 0xFFE9E9EF);
            Button modeBtn = makeVoiceButton("切换模式", 0xFF2A3040, 0xFFE9E9EF);
            Button sendBtn = makeVoiceButton("发送", 0xFF7C6CF0, 0xFFFFFFFF);
            cancelBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { hideVoicePanel(); } });
            imeBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { switchVoiceIme(); } });
            modeBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    voiceDirect = !voiceDirect;
                    getSharedPreferences("lingya_prefs", MODE_PRIVATE).edit()
                        .putString("voiceMode", voiceDirect ? "direct" : "edit").apply();
                    if (voiceTitle != null) voiceTitle.setText(voiceDirect ? "语音输入（识别后自动发送）" : "语音输入（识别后可修改再发）");
                    toast("语音转文字后：" + (voiceDirect ? "直接发送" : "先编辑再发"));
                    if (voiceDirect && voiceEdit != null) {
                        String t = voiceEdit.getText() == null ? "" : voiceEdit.getText().toString().trim();
                        voiceHandler.removeCallbacks(voiceAutoSend);
                        if (!t.isEmpty()) voiceHandler.postDelayed(voiceAutoSend, 1800);
                    }
                }
            });
            sendBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    deliverVoice(voiceEdit == null ? "" : voiceEdit.getText().toString());
                }
            });
            addVoiceRowButton(row, cancelBtn);
            addVoiceRowButton(row, imeBtn);
            addVoiceRowButton(row, modeBtn);
            addVoiceRowButton(row, sendBtn);
            panel.addView(row);

            voiceEdit.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable s) {
                    if (voiceDirect && !voiceDelivered) {
                        voiceHandler.removeCallbacks(voiceAutoSend);
                        String t = s == null ? "" : s.toString().trim();
                        if (!t.isEmpty()) voiceHandler.postDelayed(voiceAutoSend, 1800);
                    }
                }
            });

            root.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(70);
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
            voiceWm.addView(root, lp);
            voiceView = root;
            showVoiceKeyboard();
        } catch (Exception e) {
            voiceView = null;
            voiceEdit = null;
            voiceWm = null;
            toast("打开语音框失败：" + e.getMessage());
        }
    }

    public void hideVoicePanel() {
        voiceHandler.removeCallbacks(voiceAutoSend);
        try {
            if (voiceEdit != null) {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(voiceEdit.getWindowToken(), 0);
            }
        } catch (Exception e) { }
        try {
            if (voiceView != null && voiceWm != null) voiceWm.removeView(voiceView);
        } catch (Exception e) { }
        voiceView = null;
        voiceEdit = null;
        voiceWm = null;
    }

    private Button makeVoiceButton(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(13);
        b.setAllCaps(false);
        b.setBackgroundColor(bgColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void addVoiceRowButton(LinearLayout row, Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(4);
        b.setLayoutParams(lp);
        row.addView(b);
    }

    private void showVoiceKeyboard() {
        if (voiceEdit == null) return;
        voiceEdit.requestFocus();
        voiceEdit.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(voiceEdit, InputMethodManager.SHOW_IMPLICIT);
                } catch (Exception e) { }
            }
        }, 250);
    }

    private void switchVoiceIme() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (Exception e) { }
    }

    private void deliverVoice(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) { toast("识别结果为空"); return; }
        if (voiceDelivered) return;
        voiceDelivered = true;
        voiceHandler.removeCallbacks(voiceAutoSend);
        try {
            LingyaNativePlugin.emitVoice(t);
            toast("已发给芽芽");
            hideVoicePanel();
        } catch (Exception e) {
            voiceDelivered = false;
            toast("发送失败：" + e.getMessage());
        }
    }

    /** 当前页悬浮回复/工具状态卡片，由后台 H5 推送文字。 */
    public void updateChatOverlay(String text, boolean busy) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) { hideChatOverlay(); return; }
        try {
            if (chatView == null) {
                chatWm = (WindowManager) getSystemService(WINDOW_SERVICE);
                FrameLayout root = new FrameLayout(this);
                root.setPadding(dp(12), 0, dp(12), 0);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(14), dp(10), dp(14), dp(10));
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(dp(18));
                bg.setColor(0xFF171B24);
                card.setBackground(bg);

                LinearLayout head = new LinearLayout(this);
                head.setOrientation(LinearLayout.HORIZONTAL);
                head.setGravity(Gravity.CENTER_VERTICAL);
                Button close = makeVoiceButton("×", 0xFF2A3040, 0xFFE9E9EF);
                close.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { hideChatOverlay(); }
                });
                head.addView(close);
                chatTitle = new TextView(this);
                chatTitle.setText("芽芽");
                chatTitle.setTextColor(0xFFE9E9EF);
                chatTitle.setTextSize(15);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
                tlp.leftMargin = dp(8);
                head.addView(chatTitle, tlp);
                card.addView(head);

                ScrollView sc = new ScrollView(this);
                chatText = new TextView(this);
                chatText.setTextColor(0xFFDFE2EC);
                chatText.setTextSize(14);
                chatText.setLineSpacing(dp(2), 1f);
                chatText.setText(t);
                sc.addView(chatText);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(170));
                card.addView(sc, slp);

                root.addView(card, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                lp.y = dp(70);
                chatWm.addView(root, lp);
                chatView = root;
            }
            if (chatText != null) chatText.setText(t);
            if (chatTitle != null) chatTitle.setText(busy ? "芽芽 · 正在处理…" : "芽芽");
        } catch (Exception e) {
            hideChatOverlay();
        }
    }

    public void hideChatOverlay() {
        try {
            if (chatView != null && chatWm != null) chatWm.removeView(chatView);
        } catch (Exception e) { }
        chatView = null;
        chatText = null;
        chatTitle = null;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    public static boolean isEnabled(Context c) {
        try {
            if (instance != null) return true;
            String enabled = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (TextUtils.isEmpty(enabled)) return false;
            ComponentName cn = new ComponentName(c, LingyaAccessibilityService.class);
            return enabled.contains(cn.flattenToString()) || enabled.contains(cn.flattenToShortString())
                || enabled.contains(c.getPackageName() + "/" + LingyaAccessibilityService.class.getName());
        } catch (Exception e) { return false; }
    }

    public static String currentPackage() {
        if (instance == null) return "";
        try {
            AccessibilityNodeInfo root = instance.getRootInActiveWindow();
            if (root == null) return "";
            CharSequence p = root.getPackageName();
            return p == null ? "" : p.toString();
        } catch (Exception e) { return ""; }
    }

    private static boolean isBlocked(String pkg) {
        if (pkg == null) return false;
        for (String b : BLOCKED_PACKAGES) if (pkg.equals(b)) return true;
        return false;
    }

    private static String check() {
        if (instance == null) return "ERR: 无障碍服务未开启，请到 设置→无障碍 打开「灵芽·手机操作」";
        if (paused) return "PAUSED: 手机操作已停止，点「恢复」后可继续";
        return null;
    }

    public static String readScreen() { String err = check(); return err != null ? err : instance.doRead(); }
    public static String clickText(String text) { String err = check(); return err != null ? err : instance.doClick(text); }
    public static String swipe(String dir) { String err = check(); return err != null ? err : instance.doSwipe(dir); }
    public static String global(String action) { String err = check(); return err != null ? err : instance.doGlobal(action); }

    private String blockedMsg() {
        String p = currentPackage();
        if (isBlocked(p)) return "BLOCKED: 受保护 App（" + p + "）不读取、不操作";
        if (whitelistEnabled() && !isWhitelisted(p)) {
            return "BLOCKED: 当前 App（" + p + "）不在白名单，不读取、不操作";
        }
        return null;
    }

    private boolean whitelistEnabled() {
        try {
            return getSharedPreferences("lingya_prefs", MODE_PRIVATE).getBoolean("whitelistOn", false);
        } catch (Exception e) { return false; }
    }

    private boolean isWhitelisted(String pkg) {
        if (TextUtils.isEmpty(pkg)) return false;
        try {
            String list = getSharedPreferences("lingya_prefs", MODE_PRIVATE).getString("whitelist", "");
            if (TextUtils.isEmpty(list)) return false;
            for (String s : list.split(",")) {
                if (pkg.equals(s.trim())) return true;
            }
        } catch (Exception e) { }
        return false;
    }

    private String doRead() {
        String b = blockedMsg(); if (b != null) return b;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "ERR: 读不到当前屏幕（当前界面可能不支持无障碍）";
            StringBuilder sb = new StringBuilder();
            collect(root, sb, 0);
            String out = sb.toString().trim();
            if (out.length() == 0) return "ERR: 当前屏幕没有可读文字";
            if (out.length() > 3500) out = out.substring(0, 3500);
            return "OK: 当前 App=" + currentPackage() + "\n" + out;
        } catch (Exception e) { return "ERR: " + e.getMessage(); }
    }

    private void collect(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > 30 || sb.length() > 3500) return;
        try {
            if (node.isPassword()) return;
            if (node.isVisibleToUser()) {
                CharSequence t = node.getText();
                CharSequence d = node.getContentDescription();
                if (!TextUtils.isEmpty(t)) sb.append(t).append('\n');
                if (!TextUtils.isEmpty(d)) sb.append("[说明] ").append(d).append('\n');
            }
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) collect(node.getChild(i), sb, depth + 1);
        } catch (Exception e) { }
    }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo node, String text, int depth) {
        if (node == null || depth > 30) return null;
        try {
            if (!node.isPassword()) {
                CharSequence t = node.getText();
                CharSequence d = node.getContentDescription();
                if (t != null && t.toString().contains(text)) return node;
                if (d != null && d.toString().contains(text)) return node;
            }
            int n = node.getChildCount();
            for (int i = 0; i < n; i++) {
                AccessibilityNodeInfo r = find(node.getChild(i), text, depth + 1);
                if (r != null) return r;
            }
        } catch (Exception e) { }
        return null;
    }

    private String doClick(String text) {
        if (TextUtils.isEmpty(text)) return "ERR: 缺少要点击的文字";
        String b = blockedMsg(); if (b != null) return b;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return "ERR: 读不到当前屏幕";
            AccessibilityNodeInfo node = find(root, text, 0);
            if (node == null) return "ERR: 没找到「" + text + "」";
            AccessibilityNodeInfo p = node;
            while (p != null) {
                if (p.isClickable() && p.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return "OK: 已点击「" + text + "」";
                p = p.getParent();
            }
            Rect r = new Rect(); node.getBoundsInScreen(r);
            if (r.width() > 0 && r.height() > 0 && tap(r.centerX(), r.centerY())) return "OK: 已点按「" + text + "」";
            return "ERR: 找到了但不可点击";
        } catch (Exception e) { return "ERR: " + e.getMessage(); }
    }

    private boolean tap(int x, int y) {
        if (Build.VERSION.SDK_INT < 24) return false;
        try {
            Path p = new Path(); p.moveTo(x, y);
            GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p, 0, 80);
            GestureDescription g = new GestureDescription.Builder().addStroke(s).build();
            return dispatchGesture(g, null, null);
        } catch (Exception e) { return false; }
    }

    private String doSwipe(String dir) {
        String b = blockedMsg(); if (b != null) return b;
        if (Build.VERSION.SDK_INT < 24) return "ERR: 系统版本不支持手势";
        try {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            int w = dm.widthPixels, h = dm.heightPixels;
            int cx = w / 2, cy = h / 2;
            int x1, y1, x2, y2;
            if ("up".equalsIgnoreCase(dir)) { x1 = cx; y1 = (int) (h * 0.75); x2 = cx; y2 = (int) (h * 0.30); }
            else if ("down".equalsIgnoreCase(dir)) { x1 = cx; y1 = (int) (h * 0.30); x2 = cx; y2 = (int) (h * 0.75); }
            else if ("left".equalsIgnoreCase(dir)) { x1 = (int) (w * 0.80); y1 = cy; x2 = (int) (w * 0.20); y2 = cy; }
            else if ("right".equalsIgnoreCase(dir)) { x1 = (int) (w * 0.20); y1 = cy; x2 = (int) (w * 0.80); y2 = cy; }
            else return "ERR: 方向只能是 up/down/left/right";
            Path p = new Path(); p.moveTo(x1, y1); p.lineTo(x2, y2);
            GestureDescription.StrokeDescription s = new GestureDescription.StrokeDescription(p, 0, 300);
            GestureDescription g = new GestureDescription.Builder().addStroke(s).build();
            boolean ok = dispatchGesture(g, null, null);
            return ok ? "OK: 已向" + dir + "滑动" : "ERR: 滑动失败";
        } catch (Exception e) { return "ERR: " + e.getMessage(); }
    }

    private String doGlobal(String action) {
        try {
            int a;
            if ("back".equalsIgnoreCase(action)) a = GLOBAL_ACTION_BACK;
            else if ("home".equalsIgnoreCase(action)) a = GLOBAL_ACTION_HOME;
            else if ("recents".equalsIgnoreCase(action)) a = GLOBAL_ACTION_RECENTS;
            else return "ERR: 未知动作（back/home/recents）";
            return performGlobalAction(a) ? "OK: 已执行 " + action : "ERR: 执行失败";
        } catch (Exception e) { return "ERR: " + e.getMessage(); }
    }
}
