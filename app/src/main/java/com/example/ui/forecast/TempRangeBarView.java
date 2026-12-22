package com.example.ui.forecast;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.R;

/**
 * Apple/Google-Weather style proportional temperature range pill bar for 7-14 day forecasts.
 */
public class TempRangeBarView extends View {

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private double weekMin = 10.0;
    private double weekMax = 35.0;
    private double dayMin = 18.0;
    private double dayMax = 28.0;

    public TempRangeBarView(Context context) {
        super(context);
        init(context);
    }

    public TempRangeBarView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public TempRangeBarView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context ctx) {
        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(ContextCompat.getColor(ctx, R.color.home_vertical_divider));
        barPaint.setStyle(Paint.Style.FILL);
    }

    public void setRange(double weekMin, double weekMax, double dayMin, double dayMax) {
        this.weekMin = weekMin;
        this.weekMax = Math.max(weekMin + 1.0, weekMax);
        this.dayMin = dayMin;
        this.dayMax = Math.max(dayMin, dayMax);
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float radius = h * 0.5f;
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, trackPaint);

        double span = Math.max(1.0, weekMax - weekMin);
        float startFrac = (float) Math.max(0.0, Math.min(1.0, (dayMin - weekMin) / span));
        float endFrac = (float) Math.max(startFrac + 0.12f, Math.min(1.0, (dayMax - weekMin) / span));

        float left = startFrac * w;
        float right = Math.max(left + h, endFrac * w);
        if (right > w) {
            right = w;
            left = Math.max(0f, right - h);
        }

        int[] colors = new int[]{
                Color.parseColor("#38BDF8"),
                Color.parseColor("#22C55E"),
                Color.parseColor("#F59E0B"),
                Color.parseColor("#EF4444")
        };
        barPaint.setShader(new LinearGradient(0f, 0f, w, 0f, colors, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(left, 0f, right, h, radius, radius, barPaint);
    }
}
