package com.dsh.mute;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioManager;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 完全免 root：勿扰权限负责铃声与通知，AudioManager 负责各条音量流。 */
public final class MuteCore {

    private static final String PREF = "mute_state";
    private static final String KEY_ON = "muted";
    private static final String KEY_BACKUP = "backup";
    private static final String KEY_POLICY_ASKED = "policy_asked";

    /** AudioManager.STREAM_BLUETOOTH_SCO = 6（部分平台 jar 未导出该常量）。 */
    private static final int STREAM_BT_SCO = 6;

    private static final int[] STREAMS = new int[] {
            AudioManager.STREAM_VOICE_CALL,
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_RING,
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_ALARM,
            AudioManager.STREAM_NOTIFICATION,
            STREAM_BT_SCO,
    };

    private static final String ON_ALIAS = "com.dsh.mute.OnAlias";
    private static final String OFF_ALIAS = "com.dsh.mute.OffAlias";

    private MuteCore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static boolean isMuted(Context c) {
        return prefs(c).getBoolean(KEY_ON, false);
    }

    public static boolean hasPolicyAccess(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        return nm != null && nm.isNotificationPolicyAccessGranted();
    }

    /**
     * 切换静音。返回 true 表示真正静音成功（勿扰已切到完全静默，或所有音量流都压到最小）。
     */
    public static boolean setMuted(Context c, boolean on) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        SharedPreferences sp = prefs(c);
        boolean policy = nm != null && nm.isNotificationPolicyAccessGranted();
        StringBuilder log = new StringBuilder(time()).append(" -> ").append(on ? "MUTE" : "UNMUTE")
                .append(" policy=").append(policy).append('\n');

        boolean dndOk = false;
        boolean volOk = true;

        if (on) {
            if (!sp.getBoolean(KEY_ON, false)) {
                sp.edit().putString(KEY_BACKUP, backup(am)).apply();
            }
            // 不看 isNotificationPolicyAccessGranted 的结果，直接试：某些 ROM 这个查询不准。
            try {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE);
                dndOk = true;
                log.append("dnd=NONE ok (policy flag=").append(policy).append(")\n");
            } catch (Exception e) {
                log.append("dnd fail ").append(e.getClass().getSimpleName()).append('\n');
            }
            try {
                am.setRingerMode(AudioManager.RINGER_MODE_SILENT);
                log.append("ringer=SILENT ok\n");
            } catch (Exception e) {
                log.append("ringer fail ").append(e.getClass().getSimpleName()).append('\n');
            }
            for (int s : STREAMS) {
                boolean ok = muteStream(am, s, log);
                if (!ok) volOk = false;
            }
        } else {
            try {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL);
            } catch (Exception ignored) {}
            try {
                am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
            } catch (Exception ignored) {}
            restore(am, sp.getString(KEY_BACKUP, ""));
            log.append("restored\n");
            volOk = true;
        }
        sp.edit().putBoolean(KEY_ON, on).apply();
        writeLog(c, log.toString());
        return !on || dndOk || volOk;
    }

    private static boolean muteStream(AudioManager am, int stream, StringBuilder log) {
        int min = 0;
        try {
            min = am.getStreamMinVolume(stream);
        } catch (Exception ignored) {}
        try {
            am.setStreamVolume(stream, min, 0);
        } catch (Exception ignored) {}
        int v = am.getStreamVolume(stream);
        int start = v;
        for (int i = 0; i < 40 && v > min; i++) {
            try {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0);
            } catch (Exception e) {
                break;
            }
            int nv = am.getStreamVolume(stream);
            if (nv == v) break;
            v = nv;
        }
        log.append('s').append(stream).append(' ').append(start).append("->").append(v)
                .append(v <= min ? " ok" : " blocked").append('\n');
        return v <= min;
    }

    private static String backup(AudioManager am) {
        StringBuilder sb = new StringBuilder();
        for (int s : STREAMS) {
            try {
                sb.append(s).append(':').append(am.getStreamVolume(s)).append(';');
            } catch (Exception ignored) {}
        }
        return sb.toString();
    }

    private static void restore(AudioManager am, String data) {
        for (String part : data.split(";")) {
            int i = part.indexOf(':');
            if (i <= 0) continue;
            try {
                am.setStreamVolume(Integer.parseInt(part.substring(0, i)),
                        Integer.parseInt(part.substring(i + 1)), 0);
            } catch (Exception ignored) {}
        }
    }

    /** 桌面图标跟随状态：只留一个启用的 alias。 */
    public static void updateAlias(Context c, boolean muted) {
        PackageManager pm = c.getPackageManager();
        ComponentName on = new ComponentName(c.getPackageName(), ON_ALIAS);
        ComponentName off = new ComponentName(c.getPackageName(), OFF_ALIAS);
        try {
            pm.setComponentEnabledSetting(muted ? off : on,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
            pm.setComponentEnabledSetting(muted ? on : off,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        } catch (Exception ignored) {}
    }

    private static String time() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    static void writeLog(Context c, String text) {
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir == null) return;
            if (!dir.exists()) dir.mkdirs();
            FileOutputStream out = new FileOutputStream(new File(dir, "log.txt"), true);
            out.write(text.getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {}
    }
}
