package com.self.agentchat;

import android.content.Intent;
import android.provider.Settings;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

@CapacitorPlugin(name = "LingyaNative")
public class LingyaNativePlugin extends Plugin {

    @PluginMethod
    public void status(PluginCall call) {
        JSObject r = new JSObject();
        r.put("accessibility", LingyaAccessibilityService.isEnabled(getContext()));
        r.put("paused", LingyaAccessibilityService.paused);
        r.put("currentPackage", LingyaAccessibilityService.currentPackage());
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
