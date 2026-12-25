package com.self.agentchat;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

public class LingyaVoiceActivity extends Activity implements RecognitionListener {
    private static volatile LingyaVoiceActivity active;
    private SpeechRecognizer recognizer;
    private TextView status;
    private EditText edit;
    private Button sendBtn;
    private Button retryBtn;
    private Button cancelBtn;
    private boolean direct = false;
    private boolean delivered = false;
    private boolean listening = false;
    private boolean usingOffline = false;
    private int serviceIndex = 0; // 0=高通离线, 1=设备端, 2=系统默认
    private boolean heardAudio = false;
    private long lastRmsAt = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable noAudioTimeout = new Runnable() {
        @Override public void run() {
            if (listening && !heardAudio) {
                listening = false;
                if (serviceIndex < 2) {
                    serviceIndex++;
                    status.setText("没检测到麦克风收音，切换识别服务…");
                    startListening();
                } else {
                    status.setText("没检测到麦克风收音。请检查是否被其他 App 占用，或改用键盘语音。");
                }
            }
        }
    };
    private static final int REQ_MIC = 71;

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        active = this;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setBackgroundDrawable(new ColorDrawable(0x99000000));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        direct = "direct".equals(getSharedPreferences("lingya_prefs", MODE_PRIVATE).getString("voiceMode", "edit"));
        buildUi();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } else {
            startListening();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startListening();
            } else {
                if (status != null) status.setText("没有麦克风权限，无法语音。可点「取消」后到系统设置授予。");
                toast("需要麦克风权限");
            }
        }
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x66000000);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(16), dp(18), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(0xFF171B24);
        panel.setBackground(bg);

        status = new TextView(this);
        status.setTextColor(0xFFE9E9EF);
        status.setTextSize(16);
        status.setText("正在准备语音…");
        panel.addView(status);

        edit = new EditText(this);
        edit.setHint("识别结果可在这里修改");
        edit.setHintTextColor(0xFF8B90A0);
        edit.setTextColor(0xFFFFFFFF);
        edit.setTextSize(16);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        edit.setBackgroundColor(0xFF212836);
        edit.setPadding(dp(10), dp(10), dp(10), dp(10));
        edit.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(10);
        panel.addView(edit, elp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(10), 0, 0);
        cancelBtn = makeBtn("取消", 0xFF2A3040, 0xFFE9E9EF);
        retryBtn = makeBtn("重说", 0xFF2A3040, 0xFFE9E9EF);
        sendBtn = makeBtn("发送", 0xFF7C6CF0, 0xFFFFFFFF);
        cancelBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        retryBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { serviceIndex = 0; startListening(); } });
        sendBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { deliver(edit.getText() == null ? "" : edit.getText().toString()); } });
        row.addView(cancelBtn);
        row.addView(retryBtn);
        row.addView(sendBtn);
        panel.addView(row);

        if (direct) {
            edit.setVisibility(View.GONE);
            sendBtn.setVisibility(View.GONE);
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.setMargins(dp(12), 0, dp(12), dp(28));
        root.addView(panel, lp);
        setContentView(root);
    }

    private Button makeBtn(String text, int bgColor, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(textColor);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setBackgroundColor(bgColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void startListening() {
        if (listening) return;
        delivered = false;
        heardAudio = false;
        handler.removeCallbacks(noAudioTimeout);
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                if (status != null) status.setText("此手机没有可用的语音识别服务（系统设置里可安装/启用语音服务）");
                return;
            }
            if (recognizer != null) { try { recognizer.destroy(); } catch (Exception e) { } }
            recognizer = null;
            usingOffline = false;
            // 0. 魅族高通离线服务；1. 设备端识别；2. 系统默认。
            if (serviceIndex <= 0 && Build.VERSION.SDK_INT >= 31) {
                try {
                    ComponentName qc = new ComponentName(
                        "com.qualcomm.qti.voiceai.speech",
                        "com.qualcomm.qti.voiceai.speech.SpeechRecognitionService");
                    Intent svc = new Intent("android.speech.RecognitionService");
                    svc.setComponent(qc);
                    ResolveInfo ri = getPackageManager().resolveService(svc, 0);
                    if (ri != null) {
                        recognizer = SpeechRecognizer.createSpeechRecognizer(this, qc);
                        usingOffline = true;
                    }
                } catch (Exception e) { recognizer = null; usingOffline = false; }
            }
            if (recognizer == null && serviceIndex <= 1 && Build.VERSION.SDK_INT >= 33) {
                try {
                    recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
                    usingOffline = true;
                } catch (Exception e) { recognizer = null; usingOffline = false; }
            }
            if (recognizer == null) {
                serviceIndex = 2;
                recognizer = SpeechRecognizer.createSpeechRecognizer(this);
                usingOffline = false;
            }
            recognizer.setRecognitionListener(this);
            Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "zh-CN");
            it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            it.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            it.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
            it.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000L);
            it.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            if (edit != null) edit.setText("");
            if (sendBtn != null) sendBtn.setEnabled(false);
            listening = true;
            status.setText("正在听… 松开手指即停止");
            recognizer.startListening(it);
            handler.postDelayed(noAudioTimeout, 6500);
        } catch (Exception e) {
            listening = false;
            status.setText("启动语音失败：" + e.getMessage());
        }
    }

    public static void stopIfActive() {
        LingyaVoiceActivity a = active;
        if (a != null) a.stopNow();
    }

    private void stopNow() {
        if (!listening || recognizer == null) return;
        try {
            recognizer.stopListening();
            status.setText("识别中…");
        } catch (Exception e) { }
    }

    private String best(ArrayList<String> results) {
        if (results == null || results.isEmpty()) return "";
        String s = results.get(0);
        return s == null ? "" : s.trim();
    }

    private void deliver(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) {
            status.setText("没听清，请点「重说」再说一次");
            return;
        }
        if (delivered) return;
        delivered = true;
        try {
            LingyaNativePlugin.emitVoice(t);
            toast("已发给芽芽");
            finish();
        } catch (Exception e) {
            delivered = false;
            status.setText("发送失败：" + e.getMessage());
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override public void onReadyForSpeech(Bundle params) { if (!heardAudio) status.setText("正在听… 请说话"); }
    @Override public void onBeginningOfSpeech() { heardAudio = true; handler.removeCallbacks(noAudioTimeout); status.setText("听着呢…"); }
    @Override public void onRmsChanged(float rmsdB) {
        if (!listening) return;
        long now = System.currentTimeMillis();
        if (now - lastRmsAt < 220) return;
        lastRmsAt = now;
        heardAudio = true;
        handler.removeCallbacks(noAudioTimeout);
        int lev = Math.max(0, Math.min(9, (int) ((rmsdB + 2) / 2.2f)));
        StringBuilder bars = new StringBuilder();
        for (int i = 0; i <= lev; i++) bars.append('|');
        status.setText("正在听… 麦克风 " + bars);
    }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { status.setText("识别中…"); }
    @Override public void onError(int error) {
        listening = false;
        handler.removeCallbacks(noAudioTimeout);
        boolean serviceError = error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_NETWORK
            || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT || error == SpeechRecognizer.ERROR_SERVER
            || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_AUDIO;
        if (serviceError && serviceIndex < 2) {
            serviceIndex++;
            status.setText("识别服务出错，切换下一个识别服务…");
            startListening();
            return;
        }
        String msg;
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO: msg = "录音出错"; break;
            case SpeechRecognizer.ERROR_CLIENT: msg = "客户端错误"; break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: msg = "没有麦克风权限"; break;
            case SpeechRecognizer.ERROR_NETWORK: msg = "语音服务网络错误（Google 语音可能被网络拦住）"; break;
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: msg = "语音服务网络超时"; break;
            case SpeechRecognizer.ERROR_NO_MATCH: msg = "没听清"; break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: msg = "识别服务忙"; break;
            case SpeechRecognizer.ERROR_SERVER: msg = "识别服务出错"; break;
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: msg = "没听到声音"; break;
            default: msg = "错误 " + error;
        }
        status.setText("识别失败：" + msg + "，点「重说」再试");
    }
    @Override public void onResults(Bundle results) {
        listening = false;
        handler.removeCallbacks(noAudioTimeout);
        String t = best(results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
        if (t.isEmpty()) { status.setText("没听清，点「重说」再试"); return; }
        if (direct) {
            status.setText("已识别，发送中…");
            deliver(t);
        } else {
            edit.setText(t);
            edit.setSelection(t.length());
            edit.setVisibility(View.VISIBLE);
            sendBtn.setEnabled(true);
            status.setText("识别完成，可修改后发送");
        }
    }
    @Override public void onPartialResults(Bundle partialResults) {
        String t = best(partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
        if (t.isEmpty()) return;
        if (direct) status.setText("识别中：" + t);
        else {
            edit.setText(t);
            edit.setSelection(t.length());
            edit.setVisibility(View.VISIBLE);
        }
    }
    @Override public void onEvent(int eventType, Bundle params) { }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(noAudioTimeout);
        if (active == this) active = null;
        try { if (recognizer != null) recognizer.destroy(); } catch (Exception e) { }
        super.onDestroy();
    }
}
