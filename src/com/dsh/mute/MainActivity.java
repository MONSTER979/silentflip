package com.dsh.mute;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

/**
 * 桌面图标点一下 = 切换静音。
 * Theme.NoDisplay：不创建窗口，点击没有页面闪现。
 * 全部活儿丢到后台线程，onCreate 立刻返回，点击手感是即时的。
 */
public class MainActivity extends Activity {

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final Context app = getApplicationContext();

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            toast(app, R.string.toast_allow_notif, Toast.LENGTH_LONG);
            finish();
            openNotificationSettings(app);
            return;
        }

        finish();

        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean on = !MuteCore.isMuted(app);
                final boolean ok = MuteCore.setMuted(app, on);
                MuteCore.updateAlias(app, on);

                toast(app, on ? R.string.toast_muted : R.string.toast_unmuted, Toast.LENGTH_SHORT);
                if (on && !ok) {
                    toast(app, R.string.toast_need_policy, Toast.LENGTH_LONG);
                    openPolicySettings(app);
                    return;
                }
                if (on && MuteCore.shouldAskWriteSettings(app)) {
                    MuteCore.markAskedWriteSettings(app);
                    toast(app, R.string.toast_need_write, Toast.LENGTH_LONG);
                    openWriteSettings(app);
                }
            }
        }, "mute-toggle").start();
    }

    private static void toast(final Context c, final int res, final int duration) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(c, res, duration).show();
            }
        });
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
