package com.self.agentchat;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/** 先调起系统录屏授权，再把授权结果交给前台录屏服务。 */
public class LingyaRecordActivity extends Activity {
    private static final int REQ = 9001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            if (mgr == null) { finish(); return; }
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开录屏授权：" + e.getMessage(), Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ) return;
        try {
            if (resultCode == RESULT_OK && data != null) {
                Intent svc = new Intent(this, LingyaRecordService.class);
                svc.setAction(LingyaRecordService.ACTION_START);
                svc.putExtra("resultCode", resultCode);
                svc.putExtra("data", data);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc); else startService(svc);
            } else {
                Toast.makeText(this, "未授权录屏", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "启动录屏失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
