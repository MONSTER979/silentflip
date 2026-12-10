package com.dsh.mute;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/**
 * 桌面图标点一下 = 切换静音。
 * 使用 Theme.NoDisplay：完全不创建窗口，点击图标不会有任何页面闪现。
 * 因此 onCreate 的每条分支都必须立刻 finish。
 */
public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 通知权限只影响「勿扰权限」列表里的可见性，不给的话去设置里手动开。
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, R.string.toast_allow_notif, Toast.LENGTH_LONG).show();
            finish();
            openNotificationSettings(this);
            return;
        }

        final boolean on = !MuteCore.isMuted(this);
        final boolean ok = MuteCore.setMuted(this, on);
        Toast.makeText(this, on ? R.string.toast_muted : R.string.toast_unmuted, Toast.LENGTH_SHORT).show();
        finish();
        // finish 之后立即切换图标，避免 Activity 生命周期打断
        MuteCore.updateAlias(this, on);

        if (on && !ok) {
            Toast.makeText(getApplicationContext(), R.string.toast_need_policy, Toast.LENGTH_LONG).show();
            openPolicySettings(this);
            return;
        }

        // 关振动需要「修改系统设置」权限，第一次静音时引导一次。
        if (on && MuteCore.shouldAskWriteSettings(this)) {
            MuteCore.markAskedWriteSettings(this);
            Toast.makeText(getApplicationContext(), R.string.toast_need_write, Toast.LENGTH_LONG).show();
            openWriteSettings(this);
        }
    }

    private static void openNotificationSettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception ignored) {}
    }

    private static void openPolicySettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception ignored) {}
    }

    private static void openWriteSettings(Context c) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                    .setData(Uri.parse("package:" + c.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception ignored) {}
    }
}
