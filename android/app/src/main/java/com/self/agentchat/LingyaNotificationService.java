package com.self.agentchat;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 通知监听：只读提醒，按 App 开关，内容只保存在本机。 */
public class LingyaNotificationService extends NotificationListenerService {
    public static volatile LingyaNotificationService instance;
    private static final String PREFS = "lingya_prefs";
    private static final String[] BLOCKED = {
        "com.eg.android.AlipayGphone", "com.unionpay", "com.icbc", "com.chinamworld.main",
        "com.chinamworld.bocmbci", "com.ccb", "com.bankcomm", "com.cmbchina",
        "com.android.bankabc", "com.psbc", "com.spdb.mobilebank.per",
        "com.google.android.apps.authenticator2", "com.microsoft.authenticator",
        "com.x8bit.bitwarden", "com.onepassword.android", "com.lastpass.ilockclient"
    };

    @Override public void onListenerConnected() { super.onListenerConnected(); instance = this; }
    @Override public void onListenerDisconnected() { super.onListenerDisconnected(); if (instance == this) instance = null; }

    private static boolean isBlocked(String pkg) {
        if (pkg == null) return true;
        for (String b : BLOCKED) if (pkg.equals(b)) return true;
        return false;
    }

    private static boolean isAllowed(Context c, String pkg) {
        String list = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("notifAllowed", "");
        if (TextUtils.isEmpty(list)) return false;
        for (String s : list.split(",")) if (pkg.equals(s.trim())) return true;
        return false;
    }

    public static boolean isEnabled(Context c) {
        try {
            String enabled = android.provider.Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
            if (TextUtils.isEmpty(enabled)) return false;
            return enabled.contains(c.getPackageName() + "/" + LingyaNotificationService.class.getName());
        } catch (Exception e) { return false; }
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return label == null ? pkg : label.toString();
        } catch (Exception e) { return pkg; }
    }

    private void rememberSeen(String pkg, String label) {
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            JSONArray arr = new JSONArray(p.getString("notifSeen", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (pkg.equals(o.optString("pkg"))) return;
            }
            JSONObject o = new JSONObject();
            o.put("pkg", pkg);
            o.put("label", label);
            arr.put(o);
            while (arr.length() > 40) arr.remove(0);
            p.edit().putString("notifSeen", arr.toString()).apply();
        } catch (Exception e) { }
    }

    private void audit(String action) {
        try {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            String old = p.getString("notifAudit", "");
            String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(new Date()) + " " + action;
            String next = line + "\n" + old;
            if (next.length() > 3000) next = next.substring(0, 3000);
            p.edit().putString("notifAudit", next).apply();
        } catch (Exception e) { }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn == null || sbn.getNotification() == null) return;
            String pkg = sbn.getPackageName();
            if (TextUtils.isEmpty(pkg) || pkg.equals(getPackageName()) || isBlocked(pkg)) return;
            String label = appLabel(pkg);
            rememberSeen(pkg, label);

            if (!isAllowed(this, pkg)) return;
            Bundle extras = sbn.getNotification().extras;
            if (extras == null) return;
            CharSequence title = extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = extras.getCharSequence(Notification.EXTRA_TEXT);
            CharSequence big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
            if (!TextUtils.isEmpty(big)) text = big;
            String t = title == null ? "" : title.toString().trim();
            String b = text == null ? "" : text.toString().trim();
            if (t.isEmpty() && b.isEmpty()) return;
            if (t.length() > 120) t = t.substring(0, 120);
            if (b.length() > 300) b = b.substring(0, 300);

            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            JSONArray arr = new JSONArray(p.getString("notifRecent", "[]"));
            JSONObject o = new JSONObject();
            o.put("pkg", pkg);
            o.put("label", label);
            o.put("title", t);
            o.put("text", b);
            o.put("time", System.currentTimeMillis());
            arr.put(o);
            while (arr.length() > 30) arr.remove(0);
            p.edit().putString("notifRecent", arr.toString()).apply();
            audit("收到 " + label + (t.isEmpty() ? "" : "：" + t));
        } catch (Exception e) { }
    }

    public static String snapshot(Context c) {
        try {
            SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONObject root = new JSONObject();
            root.put("enabled", isEnabled(c));
            root.put("seen", new JSONArray(p.getString("notifSeen", "[]")));
            root.put("items", new JSONArray(p.getString("notifRecent", "[]")));
            String allowed = p.getString("notifAllowed", "");
            JSONArray allowedArr = new JSONArray();
            if (!TextUtils.isEmpty(allowed)) {
                for (String s : allowed.split(",")) if (!s.trim().isEmpty()) allowedArr.put(s.trim());
            }
            root.put("allowed", allowedArr);
            root.put("audit", p.getString("notifAudit", ""));
            return root.toString();
        } catch (Exception e) { return "{}"; }
    }

    public static void setAppAllowed(Context c, String pkg, boolean allowed) {
        if (TextUtils.isEmpty(pkg)) return;
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String list = p.getString("notifAllowed", "");
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<String>();
        if (!TextUtils.isEmpty(list)) for (String s : list.split(",")) if (!s.trim().isEmpty()) set.add(s.trim());
        if (allowed) set.add(pkg); else set.remove(pkg);
        StringBuilder sb = new StringBuilder();
        for (String s : set) { if (sb.length() > 0) sb.append(','); sb.append(s); }
        p.edit().putString("notifAllowed", sb.toString()).apply();
    }

    public static void clearRecent(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("notifRecent", "[]").apply();
    }
}
