package com.self.agentchat;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.text.TextUtils;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.util.List;

@CapacitorPlugin(name = "LingyaNative")
public class LingyaNativePlugin extends Plugin {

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
