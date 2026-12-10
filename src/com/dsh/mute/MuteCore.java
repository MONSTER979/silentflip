package com.dsh.mute;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.ContentResolver;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.provider.Settings;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 静音/恢复的核心。设计目标是通用：
 * <ul>
 *   <li>能直接改音量流就改（大多数 AOSP 系 ROM 允许修改媒体音量）</li>
 *   <li>改不动的再用勿扰「完全静默」兜住</li>
 *   <li>状态一律以系统真值为准，重启、被别的应用改动后不会错乱</li>
 * </ul>
 * 全部逻辑不需要 root。
 */
public final class MuteCore {

    private static final String PREF = "mute_state";
    private static final String KEY_BACKUP = "backup";
    private static final String KEY_BACKUP_DND = "backup_dnd";
    private static final String KEY_BACKUP_VIB = "backup_vib";
    private static final String KEY_BACKUP_HAPTIC = "backup_haptic";
    private static final String KEY_BACKUP_VIB_RING = "backup_vib_ring";
    private static final String KEY_ASKED_WRITE = "asked_write_settings";

    /** AudioManager.STREAM_BLUETOOTH_SCO 的值（部分平台 jar 未导出该常量）。 */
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

    /** 日志走后台，不拖慢主路径。 */
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private static final String ON_ALIAS = "com.dsh.mute.OnAlias";
    private static final String OFF_ALIAS = "com.dsh.mute.OffAlias";

    private MuteCore() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static AudioManager audio(Context c) {
        return (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    }

    private static NotificationManager notifier(Context c) {
        return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    // ---------------------------------------------------------------- 状态

    public static boolean hasPolicyAccess(Context c) {
        NotificationManager nm = notifier(c);
        return nm != null && nm.isNotificationPolicyAccessGranted();
    }

    /** 勿扰是否处于「完全静默」。 */
    public static boolean isDndSilent(Context c) {
        try {
            NotificationManager nm = notifier(c);
            return nm != null
                    && nm.getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_NONE;
        } catch (Exception e) {
            return false;
        }
    }

    /** 是否所有音量流都已经在最小值。 */
    public static boolean allStreamsSilent(Context c) {
        AudioManager am = audio(c);
        if (am == null) return false;
        boolean anyLoud = false;
        for (int s : STREAMS) {
            try {
                if (am.getStreamVolume(s) > minOf(am, s)) anyLoud = true;
            } catch (Exception ignored) {}
        }
        return !anyLoud;
    }

    /** 系统真值：勿扰完全静默，或者所有流都压到底。 */
    public static boolean isMuted(Context c) {
        return isDndSilent(c) || allStreamsSilent(c);
    }

    // ---------------------------------------------------------------- 切换

    /**
     * @return true 表示这次切换真正生效（静音时至少有一种手段成功）。
     */
    public static boolean setMuted(Context c, boolean on) {
        AudioManager am = audio(c);
        NotificationManager nm = notifier(c);
        SharedPreferences sp = prefs(c);
        StringBuilder log = new StringBuilder(time())
                .append(" -> ").append(on ? "MUTE" : "UNMUTE")
                .append(" sdk=").append(Build.VERSION.SDK_INT)
                .append(" policy=").append(hasPolicyAccess(c)).append('\n');

        boolean dndOk = false;
        boolean volOk = true;

        if (on) {
            if (sp.getString(KEY_BACKUP, "").isEmpty()) {
                sp.edit()
                        .putString(KEY_BACKUP, backup(am))
                        .putInt(KEY_BACKUP_DND, currentFilter(nm))
                        .apply();
            }
            quietVibration(c, sp, true, log);
            dndOk = silenceDnd(nm, log);
            try {
                am.setRingerMode(AudioManager.RINGER_MODE_SILENT);
                log.append("ringer=SILENT ok\n");
            } catch (Exception e) {
                log.append("ringer fail ").append(e.getClass().getSimpleName()).append('\n');
            }
            for (int s : STREAMS) {
                if (!muteStream(am, s, log)) volOk = false;
            }
        } else {
            restoreDnd(nm, sp.getInt(KEY_BACKUP_DND, NotificationManager.INTERRUPTION_FILTER_ALL), log);
            try {
                am.setRingerMode(AudioManager.RINGER_MODE_NORMAL);
            } catch (Exception ignored) {}
            restore(am, sp.getString(KEY_BACKUP, ""), log);
            quietVibration(c, sp, false, log);
            sp.edit().remove(KEY_BACKUP).remove(KEY_BACKUP_DND)
                    .remove(KEY_BACKUP_VIB).remove(KEY_BACKUP_HAPTIC)
                    .remove(KEY_BACKUP_VIB_RING).apply();
        }

        writeLog(c, log.toString());
        return !on || dndOk || volOk;
    }

    private static boolean silenceDnd(NotificationManager nm, StringBuilder log) {
        if (nm == null) return false;
        try {
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE);
            log.append("dnd=NONE ok\n");
            return true;
        } catch (Exception e) {
            log.append("dnd fail ").append(e.getClass().getSimpleName()).append('\n');
            return false;
        }
    }

    private static void restoreDnd(NotificationManager nm, int filter, StringBuilder log) {
        if (nm == null) return;
        try {
            nm.setInterruptionFilter(filter == NotificationManager.INTERRUPTION_FILTER_NONE
                    ? NotificationManager.INTERRUPTION_FILTER_ALL : filter);
            log.append("dnd=restore(").append(filter).append(") ok\n");
        } catch (Exception e) {
            log.append("dnd restore fail ").append(e.getClass().getSimpleName()).append('\n');
        }
    }

    private static int currentFilter(NotificationManager nm) {
        try {
            return nm == null ? NotificationManager.INTERRUPTION_FILTER_ALL
                    : nm.getCurrentInterruptionFilter();
        } catch (Exception e) {
            return NotificationManager.INTERRUPTION_FILTER_ALL;
        }
    }

    private static int minOf(AudioManager am, int stream) {
        try {
            if (Build.VERSION.SDK_INT >= 28) return am.getStreamMinVolume(stream);
        } catch (Exception ignored) {}
        return 0;
    }

    /** 是否拿到「修改系统设置」权限（关振动需要它）。 */
    public static boolean canWriteSettings(Context c) {
        try {
            return Settings.System.canWrite(c);
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean shouldAskWriteSettings(Context c) {
        return !canWriteSettings(c) && !prefs(c).getBoolean(KEY_ASKED_WRITE, false);
    }

    public static void markAskedWriteSettings(Context c) {
        prefs(c).edit().putBoolean(KEY_ASKED_WRITE, true).apply();
    }

    /**
     * 振动开关：震动总开关、触摸振动、来电振动。
     * 静音时全部关掉（连点图标都不会震），恢复时按备份还原。
     */
    private static void quietVibration(Context c, SharedPreferences sp, boolean quiet, StringBuilder log) {
        if (!canWriteSettings(c)) {
            log.append("vibration skipped (no write settings)\n");
            return;
        }
        ContentResolver cr = c.getContentResolver();
        if (quiet) {
            if (!sp.contains(KEY_BACKUP_VIB)) {
                sp.edit()
                        .putInt(KEY_BACKUP_VIB, getInt(cr, Settings.System.VIBRATE_ON, 1))
                        .putInt(KEY_BACKUP_HAPTIC, getInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1))
                        .putInt(KEY_BACKUP_VIB_RING, getInt(cr, Settings.System.VIBRATE_WHEN_RINGING, 1))
                        .apply();
            }
            putInt(cr, Settings.System.VIBRATE_ON, 0);
            putInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, 0);
            putInt(cr, Settings.System.VIBRATE_WHEN_RINGING, 0);
            log.append("vibration=off (total/haptic/ringing)\n");
        } else {
            putInt(cr, Settings.System.VIBRATE_ON, sp.getInt(KEY_BACKUP_VIB, 1));
            putInt(cr, Settings.System.HAPTIC_FEEDBACK_ENABLED, sp.getInt(KEY_BACKUP_HAPTIC, 1));
            putInt(cr, Settings.System.VIBRATE_WHEN_RINGING, sp.getInt(KEY_BACKUP_VIB_RING, 1));
            log.append("vibration=restored\n");
        }
    }

    private static int getInt(ContentResolver cr, String key, int def) {
        try {
            return Settings.System.getInt(cr, key, def);
        } catch (Exception e) {
            return def;
        }
    }

    private static void putInt(ContentResolver cr, String key, int value) {
        try {
            Settings.System.putInt(cr, key, value);
        } catch (Exception ignored) {}
    }

    private static boolean muteStream(AudioManager am, int stream, StringBuilder log) {
        int min = minOf(am, stream);
        int start;
        try {
            start = am.getStreamVolume(stream);
        } catch (Exception e) {
            log.append('s').append(stream).append(" unreadable\n");
            return true;
        }
        try {
            am.setStreamVolume(stream, min, 0);
        } catch (Exception ignored) {}
        int v = start;
        try {
            v = am.getStreamVolume(stream);
        } catch (Exception ignored) {}
        // 有些 ROM 忽略 setStreamVolume，但对逐级降低放行
        for (int i = 0; i < 40 && v > min; i++) {
            try {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, 0);
            } catch (Exception e) {
                break;
            }
            int nv;
            try {
                nv = am.getStreamVolume(stream);
            } catch (Exception e) {
                break;
            }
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

    private static void restore(AudioManager am, String data, StringBuilder log) {
        if (data == null || data.isEmpty()) {
            log.append("no backup\n");
            return;
        }
        for (String part : data.split(";")) {
            int i = part.indexOf(':');
            if (i <= 0) continue;
            try {
                am.setStreamVolume(Integer.parseInt(part.substring(0, i)),
                        Integer.parseInt(part.substring(i + 1)), 0);
            } catch (Exception ignored) {}
        }
        log.append("restored\n");
    }

    // ---------------------------------------------------------------- 图标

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

    // ---------------------------------------------------------------- 杂项

    private static String time() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
    }

    static void writeLog(final Context c, final String text) {
        final Context app = c.getApplicationContext();
        try {
            IO.execute(new Runnable() {
                @Override
                public void run() {
                    FileOutputStream out = null;
                    try {
                        File dir = app.getExternalFilesDir(null);
                        if (dir == null) return;
                        if (!dir.exists()) dir.mkdirs();
                        out = new FileOutputStream(new File(dir, "log.txt"), true);
                        out.write(text.getBytes("UTF-8"));
                    } catch (Exception ignored) {
                    } finally {
                        if (out != null) try { out.close(); } catch (Exception ignored) {}
                    }
                }
            });
        } catch (Exception ignored) {}
    }
}
