package com.self.agentchat;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.provider.Settings;
import com.self.agentchat.admin.AgentDeviceAdminReceiver;
import android.text.TextUtils;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.List;

@CapacitorPlugin(name = "LingyaNative")
public class LingyaNativePlugin extends Plugin {
    private static LingyaNativePlugin instance;
    private static String pendingVoice;

    @Override
    public void load() {
        super.load();
        instance = this;
        if (pendingVoice != null) {
            String t = pendingVoice;
            pendingVoice = null;
            emitInternal(t);
        }
    }

    public static void emitVoice(String text) {
        if (instance != null) instance.emitInternal(text);
        else pendingVoice = text;
    }

    private void emitInternal(String text) {
        try {
            JSObject o = new JSObject();
            o.put("text", text);
            notifyListeners("voice", o);
        } catch (Exception e) { }
    }

    @PluginMethod
    public void setVoiceMode(PluginCall call) {
        String mode = call.getString("mode", "edit");
        getContext().getSharedPreferences("lingya_prefs", Context.MODE_PRIVATE).edit()
            .putString("voiceMode", "direct".equals(mode) ? "direct" : "edit").apply();
        call.resolve(result("OK: " + ("direct".equals(mode) ? "direct" : "edit")));
    }

    @PluginMethod
    public void setShortcuts(PluginCall call) {
        String s1 = call.getString("shortcut1", "none");
        String s2 = call.getString("shortcut2", "none");
        getContext().getSharedPreferences("lingya_prefs", Context.MODE_PRIVATE).edit()
            .putString("shortcut1", s1 == null ? "none" : s1)
            .putString("shortcut2", s2 == null ? "none" : s2).apply();
        call.resolve(result("OK: 自定义快捷已保存"));
    }

    @PluginMethod
    public void startVoice(PluginCall call) {
        try {
            if (LingyaAccessibilityService.instance != null) {
                LingyaAccessibilityService.instance.toggleVoicePanel();
                call.resolve(result(LingyaAccessibilityService.instance.voicePanelVisible() ? "OK: 打开语音" : "OK: 已收起语音"));
                return;
            }
            Intent i = new Intent(getContext(), LingyaVoiceActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            getContext().startActivity(i);
            call.resolve(result("OK: 打开语音"));
        } catch (Exception e) {
            call.reject("打开语音失败：" + e.getMessage());
        }
    }

    @PluginMethod
    public void startRecording(PluginCall call) {
        try {
            Intent i = new Intent(getContext(), LingyaRecordActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve(result("OK: 请在系统弹窗点开始录制"));
        } catch (Exception e) {
            call.reject("打开录屏授权失败：" + e.getMessage());
        }
    }

    @PluginMethod
    public void stopRecording(PluginCall call) {
        try {
            Intent i = new Intent(getContext(), LingyaRecordService.class);
            i.setAction(LingyaRecordService.ACTION_STOP);
            getContext().startService(i);
            call.resolve(result("OK: 正在停止录屏"));
        } catch (Exception e) {
            call.reject("停止录屏失败：" + e.getMessage());
        }
    }

    @PluginMethod
    public void ocrScreen(PluginCall call) {
        if (LingyaAccessibilityService.instance == null) {
            call.resolve(result("ERR: 无障碍服务未开启"));
            return;
        }
        LingyaAccessibilityService.instance.ocrCurrentScreen(new LingyaAccessibilityService.OcrCallback() {
            @Override public void onResult(String text) {
                call.resolve(result(text));
            }
        });
    }

    private boolean isDeviceOwner() {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isDeviceOwnerApp(getContext().getPackageName());
        } catch (Exception e) { return false; }
    }

    private void doAudit(String action) {
        try {
            android.content.SharedPreferences p = getContext().getSharedPreferences("lingya_prefs", Context.MODE_PRIVATE);
            String old = p.getString("doAudit", "");
            String line = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(new java.util.Date()) + " " + action;
            String next = line + "\n" + old;
            if (next.length() > 4000) next = next.substring(0, 4000);
            p.edit().putString("doAudit", next).apply();
        } catch (Exception e) { }
    }

    @PluginMethod
    public void deviceOwnerStatus(PluginCall call) {
        JSObject o = new JSObject();
        try {
            Context c = getContext();
            DevicePolicyManager dpm = (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = new ComponentName(c, AgentDeviceAdminReceiver.class);
            boolean owner = false, active = false;
            if (dpm != null) {
                owner = dpm.isDeviceOwnerApp(c.getPackageName());
                active = dpm.isAdminActive(admin);
            }
            o.put("deviceOwner", owner);
            o.put("adminActive", active);
            o.put("component", admin.flattenToString());
            o.put("command", "adb shell dpm set-device-owner " + c.getPackageName() + "/" + admin.getClassName());
            o.put("audit", c.getSharedPreferences("lingya_prefs", Context.MODE_PRIVATE).getString("doAudit", ""));
        } catch (Exception e) {
            o.put("error", e.getMessage());
        }
        call.resolve(o);
    }

    @PluginMethod
    public void deviceOwnerSetUninstallBlocked(PluginCall call) {
        try {
            if (!isDeviceOwner()) { call.resolve(result("ERR: 尚未激活 Device Owner")); return; }
            String pkg = call.getString("package", getContext().getPackageName());
            boolean blocked = call.getBoolean("blocked", false);
            DevicePolicyManager dpm = (DevicePolicyManager) getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = new ComponentName(getContext(), AgentDeviceAdminReceiver.class);
            dpm.setUninstallBlocked(admin, pkg, blocked);
            doAudit((blocked ? "防卸载开 " : "防卸载关 ") + pkg);
            call.resolve(result("OK: " + (blocked ? "已禁止卸载 " : "已允许卸载 ") + pkg));
        } catch (Exception e) { call.resolve(result("ERR: " + e.getMessage())); }
    }

    @PluginMethod
    public void deviceOwnerSetAppHidden(PluginCall call) {
        try {
            if (!isDeviceOwner()) { call.resolve(result("ERR: 尚未激活 Device Owner")); return; }
            String pkg = call.getString("package", "");
            boolean hidden = call.getBoolean("hidden", false);
            if (pkg == null || pkg.trim().isEmpty()) { call.resolve(result("ERR: 缺少包名")); return; }
            if (pkg.equals(getContext().getPackageName())) { call.resolve(result("ERR: 不能隐藏灵芽自己")); return; }
            DevicePolicyManager dpm = (DevicePolicyManager) getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = new ComponentName(getContext(), AgentDeviceAdminReceiver.class);
            boolean ok = dpm.setApplicationHidden(admin, pkg.trim(), hidden);
            doAudit((hidden ? "隐藏 App " : "恢复 App ") + pkg.trim());
            call.resolve(result(ok ? ("OK: " + (hidden ? "已隐藏 " : "已恢复 ") + pkg.trim()) : "ERR: 操作失败"));
        } catch (Exception e) { call.resolve(result("ERR: " + e.getMessage())); }
    }

    @PluginMethod
    public void deviceOwnerEnterKiosk(PluginCall call) {
        try {
            if (!isDeviceOwner()) { call.resolve(result("ERR: 尚未激活 Device Owner")); return; }
            DevicePolicyManager dpm = (DevicePolicyManager) getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = new ComponentName(getContext(), AgentDeviceAdminReceiver.class);
            dpm.setLockTaskPackages(admin, new String[]{getContext().getPackageName()});
            Activity act = getActivity();
            if (act == null) { call.resolve(result("ERR: 当前没有前台 Activity")); return; }
            act.runOnUiThread(new Runnable() {
                @Override public void run() { try { act.startLockTask(); } catch (Exception e) { } }
            });
            doAudit("进入 Kiosk");
            call.resolve(result("OK: 已进入 Kiosk（在设置页点退出 Kiosk）"));
        } catch (Exception e) { call.resolve(result("ERR: " + e.getMessage())); }
    }

    @PluginMethod
    public void deviceOwnerExitKiosk(PluginCall call) {
        try {
            Activity act = getActivity();
            if (act != null) {
                act.runOnUiThread(new Runnable() {
                    @Override public void run() { try { act.stopLockTask(); } catch (Exception e) { } }
                });
            }
            try {
                DevicePolicyManager dpm = (DevicePolicyManager) getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
                ComponentName admin = new ComponentName(getContext(), AgentDeviceAdminReceiver.class);
                if (dpm != null && dpm.isDeviceOwnerApp(getContext().getPackageName())) {
                    dpm.setLockTaskPackages(admin, new String[]{});
                }
            } catch (Exception e) { }
            doAudit("退出 Kiosk");
            call.resolve(result("OK: 已退出 Kiosk"));
        } catch (Exception e) { call.resolve(result("ERR: " + e.getMessage())); }
    }

    @PluginMethod
    public void deviceOwnerKioskStatus(PluginCall call) {
        JSObject o = new JSObject();
        try {
            ActivityManager am = (ActivityManager) getContext().getSystemService(Context.ACTIVITY_SERVICE);
            int state = (Build.VERSION.SDK_INT >= 23 && am != null) ? am.getLockTaskModeState() : 0;
            o.put("inKiosk", state != ActivityManager.LOCK_TASK_MODE_NONE);
            o.put("state", state);
        } catch (Exception e) {
            o.put("error", e.getMessage());
        }
        call.resolve(o);
    }

    @PluginMethod
    public void deviceOwnerSetPermission(PluginCall call) {
        try {
            if (!isDeviceOwner()) { call.resolve(result("ERR: 尚未激活 Device Owner")); return; }
            String pkg = call.getString("package", "");
            String perm = call.getString("permission", "");
            boolean granted = call.getBoolean("granted", false);
            if (pkg == null || pkg.trim().isEmpty() || perm == null || perm.trim().isEmpty()) {
                call.resolve(result("ERR: 包名和权限都要填")); return;
            }
            DevicePolicyManager dpm = (DevicePolicyManager) getContext().getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = new ComponentName(getContext(), AgentDeviceAdminReceiver.class);
            int state = granted ? DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                                : DevicePolicyManager.PERMISSION_GRANT_STATE_DENIED;
            dpm.setPermissionGrantState(admin, pkg.trim(), perm.trim(), state);
            doAudit((granted ? "授予权限 " : "撤销权限 ") + pkg.trim() + " " + perm.trim());
            call.resolve(result("OK: 权限状态已设置"));
        } catch (Exception e) { call.resolve(result("ERR: " + e.getMessage())); }
    }

    @PluginMethod
    public void screenshot(PluginCall call) {
        if (LingyaAccessibilityService.instance == null) {
            JSObject o = new JSObject(); o.put("result", "ERR: 无障碍服务未开启"); call.resolve(o); return;
        }
        LingyaAccessibilityService.instance.captureScreenshotData(new LingyaAccessibilityService.ShotCallback() {
            @Override public void onResult(String image, String error) {
                JSObject o = new JSObject();
                if (error != null || image == null) {
                    o.put("result", "ERR: " + (error == null ? "截屏失败" : error));
                } else {
                    o.put("result", "OK: 已截屏");
                    o.put("image", image);
                }
                call.resolve(o);
            }
        });
    }

    @PluginMethod
    public void tapXY(PluginCall call) {
        int x = call.getInt("x", 0);
        int y = call.getInt("y", 0);
        call.resolve(result(LingyaAccessibilityService.tapAt(x, y)));
    }

    @PluginMethod
    public void longPress(PluginCall call) {
        int x = call.getInt("x", 0);
        int y = call.getInt("y", 0);
        int ms = call.getInt("ms", 800);
        call.resolve(result(LingyaAccessibilityService.longPressAt(x, y, ms)));
    }

    @PluginMethod
    public void inputText(PluginCall call) {
        call.resolve(result(LingyaAccessibilityService.inputText(call.getString("text", ""))));
    }

    @PluginMethod
    public void dumpControls(PluginCall call) {
        call.resolve(result(LingyaAccessibilityService.dumpControls()));
    }

    @PluginMethod
    public void notificationStatus(PluginCall call) {
        JSObject o = new JSObject();
        o.put("enabled", LingyaNotificationService.isEnabled(getContext()));
        call.resolve(o);
    }

    @PluginMethod
    public void notificationState(PluginCall call) {
        call.resolve(result(LingyaNotificationService.snapshot(getContext())));
    }

    @PluginMethod
    public void setNotificationApp(PluginCall call) {
        LingyaNotificationService.setAppAllowed(getContext(), call.getString("pkg", ""), call.getBoolean("allowed", false));
        call.resolve(result("OK: 通知开关已保存"));
    }

    @PluginMethod
    public void clearNotifications(PluginCall call) {
        LingyaNotificationService.clearRecent(getContext());
        call.resolve(result("OK: 已清空通知"));
    }

    @PluginMethod
    public void openNotificationSettings(PluginCall call) {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject("打开通知读取设置失败：" + e.getMessage());
        }
    }

    @PluginMethod
    public void setWhitelist(PluginCall call) {
        boolean on = call.getBoolean("on", false);
        String raw = call.getString("packages", "");
        String normalized = normalizeWhitelist(raw);
        getContext().getSharedPreferences("lingya_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("whitelistOn", on)
            .putString("whitelist", normalized).apply();
        call.resolve(result("OK: 白名单已保存"));
    }

    private String normalizeWhitelist(String raw) {
        if (raw == null) raw = "";
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<String>();
        String[] parts = raw.split("[,，;；\\n]+");
        PackageManager pm = getContext().getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN, null);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        for (String part : parts) {
            String token = part.trim();
            if (token.isEmpty()) continue;
            if (token.indexOf(".") >= 0) { out.add(token); continue; }
            boolean found = false;
            for (ResolveInfo ri : apps) {
                CharSequence label = ri.loadLabel(pm);
                String lbl = label == null ? "" : label.toString();
                if (lbl.equalsIgnoreCase(token) || lbl.contains(token)) {
                    out.add(ri.activityInfo.packageName);
                    found = true;
                    break;
                }
            }
            if (!found) out.add(token);
        }
        StringBuilder sb = new StringBuilder();
        for (String s : out) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.toString();
    }

    @PluginMethod
    public void gestureAudit(PluginCall call) {
        call.resolve(result(LingyaAccessibilityService.gestureAudit()));
    }

    @PluginMethod
    public void overlayChat(PluginCall call) {
        if (LingyaAccessibilityService.instance != null) {
            LingyaAccessibilityService.instance.updateChatOverlay(
                call.getString("text", ""), call.getBoolean("busy", false));
        }
        call.resolve();
    }

    @PluginMethod
    public void status(PluginCall call) {
        JSObject r = new JSObject();
        r.put("accessibility", LingyaAccessibilityService.isEnabled(getContext()));
        r.put("paused", LingyaAccessibilityService.paused);
        r.put("currentPackage", LingyaAccessibilityService.currentPackage());
        r.put("overlay", LingyaAccessibilityService.overlayVisible());
        call.resolve(r);
    }

    @PluginMethod
    public void openAccessibilitySettings(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject("打开无障碍设置失败：" + e.getMessage());
        }
    }

    @PluginMethod
    public void readScreen(PluginCall call) { call.resolve(result(LingyaAccessibilityService.readScreen())); }

    @PluginMethod
    public void clickText(PluginCall call) { call.resolve(result(LingyaAccessibilityService.clickText(call.getString("text", "")))); }

    @PluginMethod
    public void swipe(PluginCall call) { call.resolve(result(LingyaAccessibilityService.swipe(call.getString("direction", "up")))); }

    @PluginMethod
    public void global(PluginCall call) { call.resolve(result(LingyaAccessibilityService.global(call.getString("action", "back")))); }

    @PluginMethod
    public void openApp(PluginCall call) {
        String name = call.getString("name", "");
        if (TextUtils.isEmpty(name)) { call.resolve(result("ERR: 缺少 App 名称")); return; }
        try {
            PackageManager pm = getContext().getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
            ResolveInfo hit = null;
            for (ResolveInfo ri : apps) {
                String pkg = ri.activityInfo.packageName;
                CharSequence label = ri.loadLabel(pm);
                String lbl = label == null ? "" : label.toString();
                if (pkg.equalsIgnoreCase(name) || lbl.equals(name) || lbl.contains(name)) { hit = ri; break; }
            }
            if (hit == null) { call.resolve(result("ERR: 没找到 App「" + name + "」")); return; }
            Intent launch = pm.getLaunchIntentForPackage(hit.activityInfo.packageName);
            if (launch == null) { call.resolve(result("ERR: 这个 App 没有可启动入口")); return; }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(launch);
            call.resolve(result("OK: 已打开 " + hit.loadLabel(pm)));
        } catch (Exception e) { call.resolve(result("ERR: " + e.getMessage())); }
    }

    @PluginMethod
    public void showOverlay(PluginCall call) {
        if (LingyaAccessibilityService.instance == null) { call.resolve(result("ERR: 无障碍服务未开启")); return; }
        LingyaAccessibilityService.instance.showOverlay();
        call.resolve(result(LingyaAccessibilityService.overlayVisible() ? "OK: 已显示悬浮球" : "ERR: 悬浮球显示失败"));
    }

    @PluginMethod
    public void hideOverlay(PluginCall call) {
        if (LingyaAccessibilityService.instance != null) LingyaAccessibilityService.instance.hideOverlay();
        call.resolve(result("OK: 已隐藏悬浮球"));
    }

    @PluginMethod
    public void stop(PluginCall call) {
        LingyaAccessibilityService.paused = true;
        call.resolve(result("OK: 已停止手机操作"));
    }

    @PluginMethod
    public void resume(PluginCall call) {
        LingyaAccessibilityService.paused = false;
        call.resolve(result("OK: 已恢复手机操作"));
    }

    private JSObject result(String s) {
        JSObject o = new JSObject();
        o.put("result", s == null ? "" : s);
        return o;
    }
}
