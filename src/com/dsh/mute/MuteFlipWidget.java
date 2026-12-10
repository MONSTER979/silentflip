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
 * 桌面拨片小部件：点击切换静音，并播放一段拨片动画（斜线生长 + 图标回弹）。
 * 动画靠逐帧重绘位图实现 —— RemoteViews 不支持自定义动画。
 */
public class MuteFlipWidget extends AppWidgetProvider {

    static final String ACTION_TOGGLE = "com.dsh.mute.action.WIDGET_TOGGLE";

    private static final int FRAMES = 10;
    private static final long FRAME_MS = 42;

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

        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        final boolean target = !MuteCore.isMuted(context);

        MuteCore.setMuted(app, target);
        MuteCore.updateAlias(app, target);
        playAnimation(app, !target, target, pending);
    }

    /** 从 fromMuted 状态过渡到 toMuted 状态，逐帧刷新。 */
    private void playAnimation(final Context c, final boolean fromMuted,
                               final boolean toMuted, final PendingResult pending) {
        final AppWidgetManager manager = AppWidgetManager.getInstance(c);
        final int[] ids = manager.getAppWidgetIds(new ComponentName(c, MuteFlipWidget.class));
        if (ids.length == 0) {
            pending.finish();
            return;
        }
        final Handler handler = new Handler(Looper.getMainLooper());
        final long start = SystemClock.uptimeMillis();

        Runnable tick = new Runnable() {
            @Override
            public void run() {
                long elapsed = SystemClock.uptimeMillis() - start;
                float t = elapsed / (float) (FRAMES * FRAME_MS);
                if (t > 1f) t = 1f;

                RemoteViews rv = build(c, fromMuted, toMuted, t);
                for (int id : ids) manager.updateAppWidget(id, rv);

                if (t < 1f) {
                    handler.postDelayed(this, FRAME_MS);
                } else {
                    RemoteViews settled = build(c, toMuted, 1f);
                    for (int id : ids) manager.updateAppWidget(id, settled);
                    pending.finish();
                }
            }
        };
        handler.post(tick);
    }

    // ------------------------------------------------------------------ 视图

    private static RemoteViews build(Context c, boolean muted, float t) {
        return build(c, muted, muted, t);
    }

    private static RemoteViews build(Context c, boolean from, boolean to, float t) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), R.layout.widget_muteflip);
        rv.setImageViewBitmap(R.id.widget_image, render(c, from, to, ease(t)));
        rv.setOnClickPendingIntent(R.id.widget_root, toggleIntent(c));
        rv.setContentDescription(R.id.widget_root,
                c.getString(to ? R.string.tile_muted : R.string.tile_mute));
        return rv;
    }

    private static PendingIntent toggleIntent(Context c) {
        Intent i = new Intent(c, MuteFlipWidget.class).setAction(ACTION_TOGGLE);
        return PendingIntent.getBroadcast(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static float ease(float t) {
        // easeOutBack，拨片落位时有一点回弹
        float c1 = 1.70158f;
        float c3 = c1 + 1f;
        float x = t - 1f;
        return 1f + c3 * x * x * x + c1 * x * x;
    }

    // ------------------------------------------------------------------ 绘制

    static Bitmap render(Context c, boolean fromMuted, boolean toMuted, float t) {
        int size = Math.round(96 * c.getResources().getDisplayMetrics().density);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        float s = size;
        float pad = s * 0.05f;
        RectF rect = new RectF(pad, pad, s - pad, s - pad);
        float radius = s * 0.26f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        // 底板
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF15171B);
        cv.drawRoundRect(rect, radius, radius, p);

        // 描边：绿(有声) ↔ 红(静音)，随进度过渡
        float mix = fromMuted ? (1f - t) : t;
        if (mix < 0f) mix = 0f;
        if (mix > 1f) mix = 1f;
        int ring = blend(0xFF7CD992, 0xFFFF5252, mix);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(s * 0.032f);
        p.setColor(ring);
        cv.drawRoundRect(rect, radius, radius, p);
        p.setStyle(Paint.Style.FILL);

        // 拨片整体做轻微回弹缩放
        float scale = 1f + 0.06f * (float) Math.sin(Math.PI * Math.min(1f, t));
        cv.save();
        cv.scale(scale, scale, s / 2f, s / 2f);

        drawHorn(cv, p, s, mix);
        drawSlash(cv, p, s, mix);

        cv.restore();
        return bmp;
    }

    private static void drawHorn(Canvas cv, Paint p, float s, float mix) {
        // 24x24 视口的喇叭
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

        // 声波，静音时淡出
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
        float ex = x1 + (x2 - x1) * mix;
        float ey = y1 + (y2 - y1) * mix;

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(s * 0.052f);
        p.setColor(0xFFFF5252);
        cv.drawLine(x1, y1, ex, ey, p);
        p.setStyle(Paint.Style.FILL);
    }

    // ------------------------------------------------------------------ 颜色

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
