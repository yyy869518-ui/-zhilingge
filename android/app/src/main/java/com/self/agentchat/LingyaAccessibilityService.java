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
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.OutputStream;

public class LingyaAccessibilityService extends AccessibilityService {
    public static volatile LingyaAccessibilityService instance;
    public static volatile boolean paused = false;
    private View overlayView;
    private WindowManager overlayWm;
    private View menuView;
    private WindowManager menuWm;
    private TextView ballView;
    private GradientDrawable ballBg;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideMenuTask = new Runnable() { @Override public void run() { hideMenu(); } };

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
    public void onDestroy() { hideOverlay(); if (instance == this) instance = null; super.onDestroy(); }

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
            // 单击：展开/收起小菜单；长按：只做语音输入。
            ballView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { toggleMenu(); }
            });
            ballView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { hideMenu(); startVoice(); return true; }
            });
            overlayWm.addView(ballView, lp);
            overlayView = ballView;
        } catch (Exception e) { }
    }

    public void hideOverlay() {
        hideMenu();
        uiHandler.removeCallbacks(hideMenuTask);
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

    private void toggleMenu() {
        if (menuView != null) hideMenu(); else showMenu();
    }

    private void showMenu() {
        if (menuView != null) return;
        try {
            final float density = getResources().getDisplayMetrics().density;
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            // 固定第 1 个：停止/继续；第 2 个：回灵芽。
            addMenuButton(box, paused ? "继续" : "停止", paused ? 0xFF1F6B4A : 0xFFF85149, new Runnable() {
                @Override public void run() {
                    paused = !paused; refreshBall(); hideMenu();
                    Toast.makeText(LingyaAccessibilityService.this, paused ? "已停止手机操作" : "已恢复手机操作", Toast.LENGTH_SHORT).show();
                }
            });
            addMenuButton(box, "回灵芽", 0xFF2A5F8A, new Runnable() {
                @Override public void run() { hideMenu(); openLingya(); }
            });
            SharedPreferences prefs = getSharedPreferences("lingya_prefs", MODE_PRIVATE);
            final String s1 = prefs.getString("shortcut1", "none");
            final String s2 = prefs.getString("shortcut2", "none");
            if (isShortcut(s1)) addMenuButton(box, shortcutLabel(s1), 0xFF4B5563, new Runnable() {
                @Override public void run() { hideMenu(); runShortcut(s1); }
            });
            if (isShortcut(s2)) addMenuButton(box, shortcutLabel(s2), 0xFF4B5563, new Runnable() {
                @Override public void run() { hideMenu(); runShortcut(s2); }
            });
            menuWm = (WindowManager) getSystemService(WINDOW_SERVICE);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            lp.x = (int) (66 * density);
            menuWm.addView(box, lp);
            menuView = box;
            uiHandler.removeCallbacks(hideMenuTask);
            uiHandler.postDelayed(hideMenuTask, 6000);
        } catch (Exception e) { menuView = null; }
    }

    private void addMenuButton(LinearLayout box, String label, int bgColor, final Runnable action) {
        float density = getResources().getDisplayMetrics().density;
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(bgColor);
        b.setBackground(g);
        int size = (int) (54 * density);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.topMargin = (int) (8 * density);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { action.run(); } });
        box.addView(b);
    }

    private void hideMenu() {
        uiHandler.removeCallbacks(hideMenuTask);
        try {
            if (menuView != null && menuWm != null) menuWm.removeView(menuView);
        } catch (Exception e) { }
        menuView = null;
        menuWm = null;
    }

    private boolean isShortcut(String s) { return s != null && !"none".equals(s) && !s.isEmpty(); }

    private String shortcutLabel(String s) {
        if ("screenshot".equals(s)) return "截屏";
        if ("back".equals(s)) return "返回";
        if ("home".equals(s)) return "主页";
        if ("recents".equals(s)) return "最近";
        return "";
    }

    private void runShortcut(String s) {
        if ("screenshot".equals(s)) { takeScreenshotNow(); return; }
        if ("back".equals(s)) performGlobalAction(GLOBAL_ACTION_BACK);
        else if ("home".equals(s)) performGlobalAction(GLOBAL_ACTION_HOME);
        else if ("recents".equals(s)) performGlobalAction(GLOBAL_ACTION_RECENTS);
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

    private void openLingya() {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
            if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i); }
        } catch (Exception e) { }
    }

    private void startVoice() {
        try {
            Intent i = new Intent(this, LingyaVoiceActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        } catch (Exception e) { }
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
        return null;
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
