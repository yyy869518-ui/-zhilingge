package com.self.agentchat;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 语音方案 A：使用系统输入法（搜狗/讯飞键盘）自带的语音听写。
 * 这里只负责提供一个输入框并拉起键盘；用户点键盘上的麦克风说话，
 * 文字填入输入框后，编辑模式点发送；直接模式停顿 1.8 秒自动发送。
 */
public class LingyaVoiceActivity extends Activity {
    private EditText edit;
    private Button sendBtn;
    private boolean direct = false;
    private boolean delivered = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoSend = new Runnable() {
        @Override public void run() {
            if (!direct || delivered || edit == null) return;
            String t = edit.getText() == null ? "" : edit.getText().toString().trim();
            if (!t.isEmpty()) deliver(t);
        }
    };

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setBackgroundDrawable(new ColorDrawable(0x99000000));
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        direct = "direct".equals(getSharedPreferences("lingya_prefs", MODE_PRIVATE).getString("voiceMode", "edit"));
        buildUi();
        showKeyboard();
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x66000000);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(18), dp(14), dp(18), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(0xFF171B24);
        panel.setBackground(bg);

        TextView title = new TextView(this);
        title.setText(direct ? "语音输入（识别后自动发送）" : "语音输入（识别后可修改再发）");
        title.setTextColor(0xFFE9E9EF);
        title.setTextSize(16);
        panel.addView(title);

        TextView hint = new TextView(this);
        hint.setText("点下方键盘上的麦克风图标说话（搜狗/讯飞键盘都可以）；识别出的文字会填到下面。");
        hint.setTextColor(0xFF8B90A0);
        hint.setTextSize(13);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(4);
        panel.addView(hint, hlp);

        edit = new EditText(this);
        edit.setHint("在这里说话/修改文字…");
        edit.setHintTextColor(0xFF8B90A0);
        edit.setTextColor(0xFFFFFFFF);
        edit.setTextSize(16);
        edit.setBackgroundColor(0xFF212836);
        edit.setPadding(dp(10), dp(10), dp(10), dp(10));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(10);
        panel.addView(edit, elp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(10), 0, 0);
        Button cancelBtn = makeBtn("取消", 0xFF2A3040, 0xFFE9E9EF);
        Button imeBtn = makeBtn("切换输入法", 0xFF2A3040, 0xFFE9E9EF);
        sendBtn = makeBtn("发送", 0xFF7C6CF0, 0xFFFFFFFF);
        cancelBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        imeBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { switchIme(); } });
        sendBtn.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { deliver(edit.getText() == null ? "" : edit.getText().toString()); } });
        row.addView(cancelBtn);
        row.addView(imeBtn);
        row.addView(sendBtn);
        panel.addView(row);

        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (direct && !delivered) {
                    handler.removeCallbacks(autoSend);
                    String t = s == null ? "" : s.toString().trim();
                    if (!t.isEmpty()) handler.postDelayed(autoSend, 1800);
                }
            }
        });

        // 透明 Activity 在 Android 15 上不会随键盘 resize，所以把面板放在屏幕上方，
        // 保证键盘弹起时输入框始终可见。
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.setMargins(dp(12), dp(80), dp(12), 0);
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private void showKeyboard() {
        if (edit == null) return;
        edit.requestFocus();
        edit.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT);
                } catch (Exception e) { }
            }
        }, 250);
    }

    private void switchIme() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showInputMethodPicker();
        } catch (Exception e) { }
    }

    private void deliver(String text) {
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) { toast("识别结果为空"); return; }
        if (delivered) return;
        delivered = true;
        handler.removeCallbacks(autoSend);
        try {
            LingyaNativePlugin.emitVoice(t);
            toast("已发给芽芽");
            finish();
        } catch (Exception e) {
            delivered = false;
            toast("发送失败：" + e.getMessage());
        }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(autoSend);
        super.onDestroy();
    }
}
