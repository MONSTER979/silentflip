package com.dsh.mute;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

/**
 * 桌面图标点一下 = 切换静音。透明、立即退出，像拨一下物理开关。
 */
public class MainActivity extends Activity {

    private static final int REQ_NOTIF = 1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 通知权限是勿扰权限列表里出现本应用的前提（Android 13+）。
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] { Manifest.permission.POST_NOTIFICATIONS }, REQ_NOTIF);
            Toast.makeText(this, "允许通知后再点一下", Toast.LENGTH_LONG).show();
            return;
        }

        final boolean on = !MuteCore.isMuted(this);
        final boolean ok = MuteCore.setMuted(this, on);

        if (!ok) {
            Toast.makeText(this, "系统没允许改音量，请打开「勿扰」权限", Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, on ? "已静音" : "已恢复音量", Toast.LENGTH_SHORT).show();
        }
        finish();

        final Context app = getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                MuteCore.updateAlias(app, on);
                if (!ok) {
                    try {
                        Intent i = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS);
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        app.startActivity(i);
                    } catch (Exception ignored) {}
                }
            }
        }, 350);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIF) {
            finish();
        }
    }

    @Override
    public void onBackPressed() {
        finish();
    }
}
