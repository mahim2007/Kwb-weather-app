package com.example.ui.forecast;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.R;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.ui.home.HomeForecastViews;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * International-standard smooth Bezier hourly temperature & rain probability curve
 * drawn cleanly with Android Canvas (adapts dynamically to light/dark theme and F/C units).
 */
public class HourlyTempTrendView extends View {

    private final List<WeatherSnapshot.HourlyPoint> points = new ArrayList<>();
    private boolean useFahrenheit = false;
    private PreferencesManager prefs;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rainBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tempTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint timeTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path linePath = new Path();
    private final Path fillPath = new Path();

    private int accentColor;
    private int textPrimary;
    private int textSecondary;
    private int gridColor;

    public HourlyTempTrendView(Context context) {
        super(context);
        init(context);
    }

    public HourlyTempTrendView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public HourlyTempTrendView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        accentColor = ContextCompat.getColor(ctx, R.color.home_link_blue);
        textPrimary = ContextCompat.getColor(ctx, R.color.md_on_surface);
        textSecondary = ContextCompat.getColor(ctx, R.color.md_on_surface_variant);
        gridColor = ContextCompat.getColor(ctx, R.color.home_vertical_divider);

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(2.8f * d);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setColor(accentColor);

        fillPaint.setStyle(Paint.Style.FILL);

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(1f * d);
        gridPaint.setColor(gridColor);

        rainBarPaint.setStyle(Paint.Style.FILL);
        rainBarPaint.setColor(Color.argb(65, 14, 165, 233));

        dotFillPaint.setStyle(Paint.Style.FILL);
        dotFillPaint.setColor(accentColor);

        dotStrokePaint.setStyle(Paint.Style.STROKE);
        dotStrokePaint.setStrokeWidth(2f * d);
        dotStrokePaint.setColor(ContextCompat.getColor(ctx, R.color.md_surface));

        tempTextPaint.setColor(textPrimary);
        tempTextPaint.setTextSize(11f * d);
        tempTextPaint.setFakeBoldText(true);
        tempTextPaint.setTextAlign(Paint.Align.CENTER);

        timeTextPaint.setColor(textSecondary);
        timeTextPaint.setTextSize(10f * d);
        timeTextPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setData(@Nullable List<WeatherSnapshot.HourlyPoint> hourly, @Nullable PreferencesManager prefs) {
        points.clear();
        this.prefs = prefs;
        useFahrenheit = prefs != null && "F".equals(prefs.getTempUnit());
        if (hourly != null) {
            int step = hourly.size() >= 18 ? 2 : 1;
            for (int i = 0; i < hourly.size() && points.size() < 8; i += step) {
                points.add(hourly.get(i));
            }
        }
        invalidate();
    }

    private double toUnit(double c) {
        return useFahrenheit ? (c * 9.0 / 5.0) + 32.0 : c;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (points.size() < 2) return;

        float d = getResources().getDisplayMetrics().density;
        float w = getWidth();
        float h = getHeight();
        float padLeft = 22f * d;
        float padRight = 22f * d;
        float padTop = 26f * d;
        float padBottom = 26f * d;

        float chartW = Math.max(1f, w - padLeft - padRight);
        float chartH = Math.max(1f, h - padTop - padBottom);
        float chartBottom = padTop + chartH;

        double minT = Double.MAX_VALUE;
        double maxT = -Double.MAX_VALUE;
        for (WeatherSnapshot.HourlyPoint p : points) {
            double t = toUnit(p.temperatureC);
            if (t < minT) minT = t;
            if (t > maxT) maxT = t;
        }
        double range = Math.max(3.0, maxT - minT);

        // Subtle horizontal grid lines
        canvas.drawLine(padLeft, padTop, w - padRight, padTop, gridPaint);
        canvas.drawLine(padLeft, padTop + chartH * 0.5f, w - padRight, padTop + chartH * 0.5f, gridPaint);
        canvas.drawLine(padLeft, chartBottom, w - padRight, chartBottom, gridPaint);

        int n = points.size();
        float[] xs = new float[n];
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            WeatherSnapshot.HourlyPoint p = points.get(i);
            xs[i] = padLeft + (chartW * i) / (n - 1);
            float norm = (float) ((toUnit(p.temperatureC) - minT) / range);
            ys[i] = chartBottom - (norm * chartH * 0.78f) - (chartH * 0.12f);

            // Subtle rain probability bar at bottom
            if (p.rainProbability > 0) {
                float barH = (p.rainProbability / 100f) * (chartH * 0.36f);
                float halfW = 6f * d;
                canvas.drawRoundRect(xs[i] - halfW, chartBottom - barH, xs[i] + halfW, chartBottom,
                        3f * d, 3f * d, rainBarPaint);
            }
        }

        // Smooth cubic Bezier path
        linePath.reset();
        fillPath.reset();
        linePath.moveTo(xs[0], ys[0]);
        fillPath.moveTo(xs[0], chartBottom);
        fillPath.lineTo(xs[0], ys[0]);

        for (int i = 0; i < n - 1; i++) {
            float midX = (xs[i] + xs[i + 1]) * 0.5f;
            linePath.cubicTo(midX, ys[i], midX, ys[i + 1], xs[i + 1], ys[i + 1]);
            fillPath.cubicTo(midX, ys[i], midX, ys[i + 1], xs[i + 1], ys[i + 1]);
        }
        fillPath.lineTo(xs[n - 1], chartBottom);
        fillPath.close();

        int topAlpha = Color.argb(72, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        int botAlpha = Color.argb(6, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor));
        fillPaint.setShader(new LinearGradient(0, padTop, 0, chartBottom, topAlpha, botAlpha, Shader.TileMode.CLAMP));

        canvas.drawPath(fillPath, fillPaint);
        canvas.drawPath(linePath, linePaint);

        // Dots + Temperature labels + Time labels
        for (int i = 0; i < n; i++) {
            WeatherSnapshot.HourlyPoint p = points.get(i);
            float r = (i == 0) ? 4.8f * d : 3.4f * d;
            canvas.drawCircle(xs[i], ys[i], r, dotFillPaint);
            canvas.drawCircle(xs[i], ys[i], r, dotStrokePaint);

            String tLabel = String.format(Locale.US, "%.0f°", toUnit(p.temperatureC));
            canvas.drawText(tLabel, xs[i], ys[i] - 9f * d, tempTextPaint);

            String hLabel = (i == 0)
                    ? getContext().getString(R.string.home_now_label)
                    : com.example.domain.WeatherFormatter.formatIsoHourShort(p.isoTime, prefs);
            canvas.drawText(hLabel, xs[i], h - 6f * d, timeTextPaint);
        }
    }
}
