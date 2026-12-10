package com.dsh.mute;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.RemoteViews;

/**
 * 桌面拨片小部件：点一下切换静音，同时播放拨片动画。
 *
 * 性能要点：
 * - 点击后立刻开始动画（不等系统调用），真正的静音在后台线程跑，两者并行
 * - 复用同一张 Bitmap 逐帧重绘，避免每次分配 200 KB
 * - PendingIntent 静态缓存，点击路径上不再新建对象
 */
public class MuteFlipWidget extends AppWidgetProvider {

    static final String ACTION_TOGGLE = "com.dsh.mute.action.WIDGET_TOGGLE";

    private static final int FRAMES = 8;
    private static final long FRAME_MS = 44;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static PendingIntent sToggleIntent;
    private static Bitmap sBitmap;

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        boolean muted = MuteCore.isMuted(context);
        RemoteViews rv = build(context, muted, 1f);
        for (int id : ids) manager.updateAppWidget(id, rv);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (!ACTION_TOGGLE.equals(intent.getAction())) return;

        final Context app = context.getApplicationContext();
        final PendingResult pending = goAsync();
        final boolean target = !MuteCore.isMuted(context);

        // 1) 动画立刻开始，点击就有反馈
        animate(app, target, pending);

        // 2) 真正的静音在后台跑，不挡动画
        new Thread(new Runnable() {
            @Override
            public void run() {
                MuteCore.setMuted(app, target);
                MuteCore.updateAlias(app, target);
            }
        }, "mute-toggle").start();
    }

    private void animate(final Context c, final boolean target, final PendingResult pending) {
        final AppWidgetManager manager = AppWidgetManager.getInstance(c);
        final int[] ids = manager.getAppWidgetIds(new ComponentName(c, MuteFlipWidget.class));
        if (ids.length == 0) {
            pending.finish();
            return;
        }
        final long start = SystemClock.uptimeMillis();
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                int frame = (int) ((SystemClock.uptimeMillis() - start) / FRAME_MS);
                if (frame > FRAMES) frame = FRAMES;
                RemoteViews rv = build(c, target, frame / (float) FRAMES);
                for (int id : ids) manager.updateAppWidget(id, rv);
                if (frame < FRAMES) {
                    MAIN.postDelayed(this, FRAME_MS);
                } else {
                    pending.finish();
                }
            }
        };
        MAIN.post(tick);
    }

    // ------------------------------------------------------------------ 视图

    /**
     * @param muted 目标状态（true = 已静音）
     * @param t     动画进度，1 表示已落定
     */
    private static RemoteViews build(Context c, boolean muted, float t) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_muteflip);
        rv.setImageViewBitmap(R.id.widget_image, render(c, muted, ease(t)));
        rv.setOnClickPendingIntent(R.id.widget_root, toggleIntent(c));
        rv.setContentDescription(R.id.widget_root,
                c.getString(muted ? R.string.tile_muted : R.string.tile_mute));
        return rv;
    }

    private static PendingIntent toggleIntent(Context c) {
        if (sToggleIntent == null) {
            Intent i = new Intent(c, MuteFlipWidget.class).setAction(ACTION_TOGGLE);
            sToggleIntent = PendingIntent.getBroadcast(c, 0, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }
        return sToggleIntent;
    }

    private static float ease(float t) {
        // easeOutBack，落位时带一点回弹
        float c1 = 1.70158f;
        float c3 = c1 + 1f;
        float x = t - 1f;
        return 1f + c3 * x * x * x + c1 * x * x;
    }

    // ------------------------------------------------------------------ 绘制

    private static Bitmap bitmapFor(Context c) {
        int size = Math.round(80 * c.getResources().getDisplayMetrics().density);
        if (sBitmap == null || sBitmap.getWidth() != size) {
            sBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        }
        sBitmap.eraseColor(Color.TRANSPARENT);
        return sBitmap;
    }

    static Bitmap render(Context c, boolean muted, float t) {
        Bitmap bmp = bitmapFor(c);
        Canvas cv = new Canvas(bmp);
        float s = bmp.getWidth();
        float pad = s * 0.05f;
        RectF rect = new RectF(pad, pad, s - pad, s - pad);
        float radius = s * 0.26f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // 底板
        p.setColor(0xFF15171B);
        cv.drawRoundRect(rect, radius, radius, p);

        // mix = 静音视觉程度：有声 0，静音 1
        float mix = muted ? t : (1f - t);
        if (mix < 0f) mix = 0f;
        if (mix > 1f) mix = 1f;

        // 描边：绿(有声) ↔ 红(静音)
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.032f);
        p.setColor(blend(0xFF7CD992, 0xFFFF5252, mix));
        cv.drawRoundRect(rect, radius, radius, p);
        p.setStyle(Paint.Style.FILL);

        // 轻微回弹缩放
        float scale = 1f + 0.06f * (float) Math.sin(Math.PI * Math.min(1f, t));
        cv.save();
        cv.scale(scale, scale, s / 2f, s / 2f);
        drawHorn(cv, p, s, mix);
        drawSlash(cv, p, s, mix);
        cv.restore();
        return bmp;
    }

    private static void drawHorn(Canvas cv, Paint p, float s, float mix) {
        Path horn = new Path();
        horn.moveTo(3f, 9f);
        horn.lineTo(3f, 15f);
        horn.lineTo(7f, 15f);
        horn.lineTo(12f, 20f);
        horn.lineTo(12f, 4f);
        horn.lineTo(7f, 9f);
        horn.close();

        Matrix mx = new Matrix();
        float k = s / 24f * 0.62f;
        mx.setScale(k, k);
        mx.postTranslate((s - 24f * k) / 2f, (s - 24f * k) / 2f);
        horn.transform(mx);

        p.setColor(blend(0xFFFFFFFF, 0xFF9AA0A6, mix));
        cv.drawPath(horn, p);

        int waves = blendAlpha(0xFF7CD992, 1f - mix);
        if ((waves >>> 24) > 8) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(s * 0.028f);
            p.setColor(waves);
            float cx = s * 0.56f;
            float cy = s * 0.5f;
            RectF near = new RectF(cx - s * 0.11f, cy - s * 0.10f, cx + s * 0.11f, cy + s * 0.10f);
            RectF far = new RectF(cx - s * 0.10f, cy - s * 0.19f, cx + s * 0.19f, cy + s * 0.19f);
            cv.drawArc(near, -55f, 110f, false, p);
            cv.drawArc(far, -50f, 100f, false, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    private static void drawSlash(Canvas cv, Paint p, float s, float mix) {
        if (mix <= 0.01f) return;
        float x1 = s * 0.21f;
        float y1 = s * 0.25f;
        float x2 = s * 0.79f;
        float y2 = s * 0.75f;

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(s * 0.052f);
        p.setColor(0xFFFF5252);
        cv.drawLine(x1, y1, x1 + (x2 - x1) * mix, y1 + (y2 - y1) * mix, p);
        p.setStyle(Paint.Style.FILL);
    }

    private static int blend(int from, int to, float t) {
        float a = Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t;
        float r = Color.red(from) + (Color.red(to) - Color.red(from)) * t;
        float g = Color.green(from) + (Color.green(to) - Color.green(from)) * t;
        float b = Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t;
        return Color.argb((int) a, (int) r, (int) g, (int) b);
    }

    private static int blendAlpha(int color, float alpha) {
        return Color.argb((int) (Color.alpha(color) * Math.max(0f, Math.min(1f, alpha))),
                Color.red(color), Color.green(color), Color.blue(color));
    }
}
