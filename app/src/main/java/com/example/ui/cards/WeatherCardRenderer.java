package com.example.ui.cards;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;

import com.example.R;
import com.example.data.model.BangladeshDirectory;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.remote.BangladeshBatchWeatherClient;
import com.example.domain.CardSummaryGenerator;
import com.example.domain.WeatherFormatter;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Studio-grade Canvas renderer producing 1080x1350px (4:5 portrait) social-media-ready
 * weather cards for Kaktarua WeatherBird with a balanced broadcast-style masthead header.
 *
 * Supports:
 * 1. National Highest & Lowest Temperature Extreme Cards (2 distinct themes)
 * 2. Detailed Single-District Weather Card with Max/Min & concise live summary
 * 3. Clean Single-Card Division Overview showing ONLY all districts' temperatures
 */
public final class WeatherCardRenderer {

    private static final int CARD_W = 1080;
    private static final int CARD_H = 1350;
    private static final float PAD = 68f;

    public enum CardTempMode {
        LAST_24H,
        LIVE_CURRENT
    }

    private WeatherCardRenderer() {}

    // =========================================================================
    // 1. NATIONAL EXTREME CARD (Highest or Lowest Temperature District)
    // =========================================================================
    public static Bitmap renderExtremeCard(
            Context context,
            BangladeshBatchWeatherClient.DistrictWeatherData data,
            boolean isHighest,
            String summary,
            PreferencesManager prefs
    ) {
        return renderExtremeCard(context, data, isHighest, CardTempMode.LAST_24H, summary, prefs);
    }

    public static Bitmap renderExtremeCard(
            Context context,
            BangladeshBatchWeatherClient.DistrictWeatherData data,
            boolean isHighest,
            CardTempMode mode,
            String summary,
            PreferencesManager prefs
    ) {
        boolean isLive = (mode == CardTempMode.LIVE_CURRENT);
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        boolean isBn = prefs.isBengali();

        Typeface fontRegular = loadTypeface(context, isBn, false);
        Typeface fontBold = loadTypeface(context, isBn, true);
        Typeface fontLatinBold = loadTypeface(context, false, true);

        // Clean premium editorial gradient background
        int[] bgColors = isHighest
                ? new int[]{Color.parseColor("#1D162B"), Color.parseColor("#6B2639"), Color.parseColor("#C2512D")}
                : new int[]{Color.parseColor("#0B1B36"), Color.parseColor("#0E4168"), Color.parseColor("#157A8C")};
        int glowColor = isHighest ? Color.parseColor("#44F59E0B") : Color.parseColor("#4438BDF8");
        drawPremiumBackdrop(canvas, bgColors, glowColor);

        // Balanced Top Brand Masthead: Left = Kaktarua WeatherBird emblem & title, Right = Mode & Date pill
        drawBrandHeader(context, canvas, fontRegular, fontBold, fontLatinBold, isBn, mode);

        // Category Pill Badge
        String badgeText;
        if (isLive) {
            badgeText = isHighest
                    ? (isBn ? "দেশের লাইভ সর্বোচ্চ তাপমাত্রা" : "LIVE HIGHEST TEMP • BANGLADESH")
                    : (isBn ? "দেশের লাইভ সর্বনিম্ন তাপমাত্রা" : "LIVE LOWEST TEMP • BANGLADESH");
        } else {
            badgeText = isHighest
                    ? (isBn ? "গত ২৪ ঘণ্টার সর্বোচ্চ তাপমাত্রা" : "24H HIGHEST TEMP • BANGLADESH")
                    : (isBn ? "গত ২৪ ঘণ্টার সর্বনিম্ন তাপমাত্রা" : "24H LOWEST TEMP • BANGLADESH");
        }
        int badgeBg = isHighest ? Color.parseColor("#38F97316") : Color.parseColor("#3838BDF8");
        int badgeStroke = isHighest ? Color.parseColor("#99FDBA74") : Color.parseColor("#997DD3FC");
        int badgeFg = isHighest ? Color.parseColor("#FFEDD5") : Color.parseColor("#E0F2FE");
        drawCenterPill(canvas, badgeText, 252f, badgeBg, badgeStroke, badgeFg, fontBold, isBn ? 28f : 24f);

        // District Name + Division
        String districtName = data.place.getDisplayName(isBn);
        String divisionLine = isBn
                ? BangladeshDirectory.getDivisionNameBn(data.place.divisionEn) + " বিভাগ, বাংলাদেশ"
                : data.place.divisionEn + " Division, Bangladesh";

        float titleSize = isBn ? 78f : 72f;
        Paint titlePaint = makePaint(Color.WHITE, titleSize, fontBold, Paint.Align.CENTER);
        float maxTitleW = CARD_W - 2f * PAD;
        while (titlePaint.measureText(districtName) > maxTitleW && titleSize > 44f) {
            titleSize -= 4f;
            titlePaint.setTextSize(titleSize);
        }
        canvas.drawText(districtName, CARD_W / 2f, 386f, titlePaint);

        Paint subPaint = makePaint(Color.parseColor("#CCE2F8FF"), 31f, fontRegular, Paint.Align.CENTER);
        canvas.drawText(divisionLine, CARD_W / 2f, 444f, subPaint);

        // Center Hero Temperature Glass Panel
        RectF heroPanel = new RectF(PAD, 498f, CARD_W - PAD, 826f);
        drawFrostedPanel(canvas, heroPanel, 40f, Color.parseColor("#1FFFFFFF"), Color.parseColor("#40FFFFFF"));

        // Weather Icon on Right inside hero panel
        Drawable icon = ContextCompat.getDrawable(context, WeatherFormatter.weatherIconRes(data.weatherCode));
        if (icon != null) {
            int iconSize = 192;
            int ix = (int) (heroPanel.right - 70 - iconSize);
            int iy = (int) (heroPanel.centerY() - iconSize / 2f);
            icon.setBounds(ix, iy, ix + iconSize, iy + iconSize);
            icon.draw(canvas);
        }

        // Hero Metric Label + Big Temperature on Left (1-decimal meteorological precision!)
        double heroTempC = isLive ? data.currentTempC : (isHighest ? data.maxTempC : data.minTempC);
        String heroLabel;
        if (isLive) {
            heroLabel = isHighest
                    ? (isBn ? "বর্তমান লাইভ সর্বোচ্চ" : "LIVE PEAK HIGH")
                    : (isBn ? "বর্তমান লাইভ সর্বনিম্ন" : "LIVE LOWEST NOW");
        } else {
            heroLabel = isHighest
                    ? (isBn ? "২৪ ঘণ্টার সর্বোচ্চ" : "24-HOUR PEAK HIGH")
                    : (isBn ? "২৪ ঘণ্টার সর্বনিম্ন" : "24-HOUR LOWEST");
        }
        Paint heroLabelPaint = makePaint(badgeFg, 28f, fontBold, Paint.Align.LEFT);
        canvas.drawText(heroLabel, heroPanel.left + 58f, heroPanel.top + 82f, heroLabelPaint);

        String heroTempStr = formatTempExactCard(heroTempC, prefs, isBn);
        Paint heroTempPaint = makePaint(Color.WHITE, 124f, fontBold, Paint.Align.LEFT);
        canvas.drawText(heroTempStr, heroPanel.left + 52f, heroPanel.top + 220f, heroTempPaint);

        String condStr = WeatherFormatter.weatherDescription(data.weatherCode, isBn);
        Paint condPaint = makePaint(Color.parseColor("#E6F2FF"), 32f, fontRegular, Paint.Align.LEFT);
        canvas.drawText(condStr, heroPanel.left + 58f, heroPanel.bottom - 38f, condPaint);

        // Dual Stat Pills Row
        float rowTop = 860f;
        float rowH = 122f;
        float gap = 24f;
        float halfW = (CARD_W - 2 * PAD - gap) / 2f;

        drawTempStatTile(
                canvas,
                new RectF(PAD, rowTop, PAD + halfW, rowTop + rowH),
                isBn ? "২৪ ঘণ্টার সর্বোচ্চ" : "24h High",
                formatTempExactCard(data.maxTempC, prefs, isBn),
                Color.parseColor("#FDBA74"),
                fontRegular, fontBold
        );
        drawTempStatTile(
                canvas,
                new RectF(PAD + halfW + gap, rowTop, CARD_W - PAD, rowTop + rowH),
                isBn ? "২৪ ঘণ্টার সর্বনিম্ন" : "24h Low",
                formatTempExactCard(data.minTempC, prefs, isBn),
                Color.parseColor("#7DD3FC"),
                fontRegular, fontBold
        );

        // Weather Summary Card
        RectF sumRect = new RectF(PAD, 1016f, CARD_W - PAD, 1226f);
        drawSummaryBox(
                canvas,
                sumRect,
                isBn ? "আবহাওয়া সারসংক্ষেপ" : "WEATHER SUMMARY",
                summary,
                badgeFg,
                fontRegular,
                fontBold,
                isBn
        );

        // Clean Footer
        drawBrandFooter(canvas, fontRegular, isBn);
        return bmp;
    }

    // =========================================================================
    // 2. DETAILED DISTRICT WEATHER CARD
    // =========================================================================
    public static Bitmap renderDistrictCard(
            Context context,
            BangladeshDirectory.Place place,
            WeatherSnapshot snapshot,
            String summary,
            PreferencesManager prefs
    ) {
        return renderDistrictCard(context, place, snapshot, null, CardTempMode.LAST_24H, summary, prefs);
    }

    public static Bitmap renderDistrictCard(
            Context context,
            BangladeshDirectory.Place place,
            WeatherSnapshot snapshot,
            BangladeshBatchWeatherClient.DistrictWeatherData batch24h,
            CardTempMode mode,
            String summary,
            PreferencesManager prefs
    ) {
        boolean isLive = (mode == CardTempMode.LIVE_CURRENT);
        double max24h = batch24h != null ? batch24h.maxTempC : Math.max(snapshot.todayMaxC, snapshot.temperatureC);
        double min24h = batch24h != null ? batch24h.minTempC : Math.min(snapshot.todayMinC, snapshot.temperatureC);
        double liveC = batch24h != null ? batch24h.currentTempC : snapshot.temperatureC;

        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        boolean isBn = prefs.isBengali();

        Typeface fontRegular = loadTypeface(context, isBn, false);
        Typeface fontBold = loadTypeface(context, isBn, true);
        Typeface fontLatinBold = loadTypeface(context, false, true);

        // Weather-adaptive clean palette (never noisy)
        int[] bgColors;
        int glowColor;
        if (snapshot.weatherCode >= 51) {
            bgColors = new int[]{Color.parseColor("#0F172A"), Color.parseColor("#1E3A5F"), Color.parseColor("#2B5876")};
            glowColor = Color.parseColor("#3838BDF8");
        } else if (snapshot.weatherCode == 45 || snapshot.weatherCode == 48) {
            bgColors = new int[]{Color.parseColor("#1E293B"), Color.parseColor("#334155"), Color.parseColor("#475569")};
            glowColor = Color.parseColor("#33CBD5E1");
        } else if (max24h >= 35.0) {
            bgColors = new int[]{Color.parseColor("#1E293B"), Color.parseColor("#1D4E89"), Color.parseColor("#C26D2D")};
            glowColor = Color.parseColor("#3DF59E0B");
        } else {
            bgColors = new int[]{Color.parseColor("#0C2340"), Color.parseColor("#124E78"), Color.parseColor("#0E7490")};
            glowColor = Color.parseColor("#4438BDF8");
        }
        drawPremiumBackdrop(canvas, bgColors, glowColor);

        // Balanced Top Brand Masthead: Left = Kaktarua WeatherBird emblem & title, Right = Mode & Date pill
        drawBrandHeader(context, canvas, fontRegular, fontBold, fontLatinBold, isBn, mode);

        // Top Subtitle Pill
        String tag = isLive
                ? (isBn ? "লাইভ আবহাওয়া আপডেট" : "LIVE WEATHER UPDATE")
                : (isBn ? "গত ২৪ ঘণ্টার আবহাওয়া আপডেট" : "24-HOUR WEATHER SUMMARY");
        drawCenterPill(canvas, tag, 244f, Color.parseColor("#29FFFFFF"), Color.parseColor("#55FFFFFF"),
                Color.parseColor("#E0F2FE"), fontBold, isBn ? 28f : 24f);

        // District Title & Division
        String districtName = place.getDisplayName(isBn);
        String divisionLine = isBn
                ? BangladeshDirectory.getDivisionNameBn(place.divisionEn) + " বিভাগ, বাংলাদেশ"
                : place.divisionEn + " Division, Bangladesh";

        Paint titlePaint = makePaint(Color.WHITE, isBn ? 74f : 70f, fontBold, Paint.Align.CENTER);
        canvas.drawText(districtName, CARD_W / 2f, 360f, titlePaint);

        Paint subPaint = makePaint(Color.parseColor("#D6EAF8"), 30f, fontRegular, Paint.Align.CENTER);
        canvas.drawText(divisionLine, CARD_W / 2f, 412f, subPaint);

        // Hero Weather Block
        RectF heroPanel = new RectF(PAD, 456f, CARD_W - PAD, 738f);
        drawFrostedPanel(canvas, heroPanel, 40f, Color.parseColor("#1EFFFFFF"), Color.parseColor("#3DFFFFFF"));

        Drawable icon = ContextCompat.getDrawable(context, WeatherFormatter.weatherIconRes(snapshot.weatherCode));
        if (icon != null) {
            int iconSize = 188;
            int ix = (int) (heroPanel.right - 68 - iconSize);
            int iy = (int) (heroPanel.centerY() - iconSize / 2f);
            icon.setBounds(ix, iy, ix + iconSize, iy + iconSize);
            icon.draw(canvas);
        }

        if (isLive) {
            String currentTemp = formatTempExactCard(liveC, prefs, isBn);
            Paint tempPaint = makePaint(Color.WHITE, 124f, fontBold, Paint.Align.LEFT);
            canvas.drawText(currentTemp, heroPanel.left + 56f, heroPanel.top + 158f, tempPaint);
        } else {
            String rangeText = formatTempExactShort(max24h, prefs, isBn) + " / " + formatTempExactShort(min24h, prefs, isBn);
            Paint tempPaint = makePaint(Color.WHITE, 92f, fontBold, Paint.Align.LEFT);
            canvas.drawText(rangeText, heroPanel.left + 54f, heroPanel.top + 148f, tempPaint);
        }

        String condStr = WeatherFormatter.weatherDescription(snapshot.weatherCode, isBn);
        Paint condPaint = makePaint(Color.parseColor("#F0F9FF"), 34f, fontBold, Paint.Align.LEFT);
        canvas.drawText(condStr, heroPanel.left + 58f, heroPanel.top + 220f, condPaint);

        String subHeroLine = isLive
                ? ((isBn ? "অনুভূত তাপমাত্রা: " : "Feels like ") + formatTempCard(snapshot.feelsLikeC, prefs, isBn))
                : ((isBn ? "বর্তমান লাইভ তাপমাত্রা: " : "Current live temp: ") + formatTempExactCard(liveC, prefs, isBn));
        Paint feelsPaint = makePaint(Color.parseColor("#CBD5E1"), 25f, fontRegular, Paint.Align.LEFT);
        canvas.drawText(subHeroLine, heroPanel.left + 58f, heroPanel.bottom - 24f, feelsPaint);

        // 24h Max & Min Row
        float statTop = 768f;
        float statH = 118f;
        float gap = 24f;
        float halfW = (CARD_W - 2 * PAD - gap) / 2f;

        drawTempStatTile(
                canvas,
                new RectF(PAD, statTop, PAD + halfW, statTop + statH),
                isBn ? "২৪ ঘণ্টার সর্বোচ্চ" : "24h Max Temp",
                formatTempExactCard(max24h, prefs, isBn),
                Color.parseColor("#FDBA74"),
                fontRegular, fontBold
        );
        drawTempStatTile(
                canvas,
                new RectF(PAD + halfW + gap, statTop, CARD_W - PAD, statTop + statH),
                isBn ? "২৪ ঘণ্টার সর্বনিম্ন" : "24h Min Temp",
                formatTempExactCard(min24h, prefs, isBn),
                Color.parseColor("#7DD3FC"),
                fontRegular, fontBold
        );

        // Compact 3-Metric Strip (Humidity / Rain Chance / Wind)
        int todayRainProb = 0;
        if (snapshot.daily != null && !snapshot.daily.isEmpty()) {
            todayRainProb = snapshot.daily.get(0).rainProbabilityMax;
        }
        float stripTop = 910f;
        float stripH = 92f;
        RectF stripRect = new RectF(PAD, stripTop, CARD_W - PAD, stripTop + stripH);
        drawFrostedPanel(canvas, stripRect, 26f, Color.parseColor("#17FFFFFF"), Color.parseColor("#2BFFFFFF"));

        String humVal = formatNumber(String.valueOf(snapshot.humidity), isBn) + "%";
        String rainVal = formatNumber(String.valueOf(todayRainProb), isBn) + "%";
        String windVal = formatNumber(String.valueOf(Math.round(snapshot.windSpeedKmh)), isBn)
                + (isBn ? " কিমি/ঘ" : " km/h");

        float colW = stripRect.width() / 3f;
        drawMiniMetric(canvas, stripRect.left + colW * 0.5f, stripRect.top,
                isBn ? "আর্দ্রতা" : "Humidity", humVal, fontRegular, fontBold);
        drawMiniMetric(canvas, stripRect.left + colW * 1.5f, stripRect.top,
                isBn ? "বৃষ্টির সম্ভাবনা" : "Rain Chance", rainVal, fontRegular, fontBold);
        drawMiniMetric(canvas, stripRect.left + colW * 2.5f, stripRect.top,
                isBn ? "বাতাসের গতি" : "Wind Speed", windVal, fontRegular, fontBold);

        // Subtle vertical dividers inside strip
        Paint divPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        divPaint.setColor(Color.parseColor("#2EFFFFFF"));
        divPaint.setStrokeWidth(2f);
        canvas.drawLine(stripRect.left + colW, stripRect.top + 22f, stripRect.left + colW, stripRect.bottom - 22f, divPaint);
        canvas.drawLine(stripRect.left + colW * 2f, stripRect.top + 22f, stripRect.left + colW * 2f, stripRect.bottom - 22f, divPaint);

        // Concise Editorial Weather Summary Box
        RectF sumRect = new RectF(PAD, 1028f, CARD_W - PAD, 1228f);
        drawSummaryBox(
                canvas,
                sumRect,
                isBn ? "আবহাওয়া সারসংক্ষেপ" : "WEATHER SUMMARY",
                summary,
                Color.parseColor("#7DD3FC"),
                fontRegular,
                fontBold,
                isBn
        );

        drawBrandFooter(canvas, fontRegular, isBn);
        return bmp;
    }

    // =========================================================================
    // 3. CLEAN SINGLE-CARD DIVISION TEMPERATURES OVERVIEW (District Temps ONLY)
    // =========================================================================
    public static Bitmap renderDivisionCard(
            Context context,
            BangladeshDirectory.DivisionInfo division,
            List<BangladeshBatchWeatherClient.DistrictWeatherData> districts,
            PreferencesManager prefs
    ) {
        return renderDivisionCard(context, division, districts, CardTempMode.LAST_24H, prefs);
    }

    public static Bitmap renderDivisionCard(
            Context context,
            BangladeshDirectory.DivisionInfo division,
            List<BangladeshBatchWeatherClient.DistrictWeatherData> districts,
            CardTempMode mode,
            PreferencesManager prefs
    ) {
        boolean isLive = (mode == CardTempMode.LIVE_CURRENT);
        Bitmap bmp = Bitmap.createBitmap(CARD_W, CARD_H, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        boolean isBn = prefs.isBengali();

        Typeface fontRegular = loadTypeface(context, isBn, false);
        Typeface fontBold = loadTypeface(context, isBn, true);
        Typeface fontLatinBold = loadTypeface(context, false, true);

        // Deep serene sky-navy studio gradient
        int[] bgColors = new int[]{
                Color.parseColor("#0B1F3A"),
                Color.parseColor("#113E66"),
                Color.parseColor("#0E667A")
        };
        drawPremiumBackdrop(canvas, bgColors, Color.parseColor("#3B38BDF8"));

        // Balanced Top Brand Masthead: Left = Kaktarua WeatherBird emblem & title, Right = Mode & Date pill
        drawBrandHeader(context, canvas, fontRegular, fontBold, fontLatinBold, isBn, mode);

        // Division Title & Subtitle
        String divTitle = isBn
                ? division.nameBn + " বিভাগ"
                : division.nameEn + " Division";
        String divSubtitle = isLive
                ? (isBn ? "সকল জেলার লাইভ তাপমাত্রা" : "Live District Temperatures")
                : (isBn ? "সকল জেলার গত ২৪ ঘণ্টার তাপমাত্রা" : "24-Hour District Min & Max");

        Paint titlePaint = makePaint(Color.WHITE, isBn ? 66f : 62f, fontBold, Paint.Align.CENTER);
        canvas.drawText(divTitle, CARD_W / 2f, 290f, titlePaint);

        Paint subPaint = makePaint(Color.parseColor("#CFE8FA"), 29f, fontRegular, Paint.Align.CENTER);
        canvas.drawText(divSubtitle, CARD_W / 2f, 342f, subPaint);

        // Minimal Legend Bar
        float legendY = 398f;
        Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint legendPaint = makePaint(Color.parseColor("#E2F1FC"), 24f, fontRegular, Paint.Align.LEFT);

        if (isLive) {
            String liveLegend = isBn ? "বর্তমান লাইভ তাপমাত্রা" : "Current Live Temp";
            float w1 = legendPaint.measureText(liveLegend);
            float startX = (CARD_W - (24f + w1)) / 2f;
            dotPaint.setColor(Color.parseColor("#38BDF8"));
            canvas.drawCircle(startX + 8f, legendY - 8f, 8f, dotPaint);
            canvas.drawText(liveLegend, startX + 24f, legendY, legendPaint);
        } else {
            String maxLegend = isBn ? "২৪ ঘণ্টার সর্বোচ্চ" : "24h Max";
            String minLegend = isBn ? "২৪ ঘণ্টার সর্বনিম্ন" : "24h Min";
            float w1 = legendPaint.measureText(maxLegend);
            float w2 = legendPaint.measureText(minLegend);
            float totalLegendW = 24f + w1 + 52f + 24f + w2;
            float startX = (CARD_W - totalLegendW) / 2f;

            dotPaint.setColor(Color.parseColor("#FDBA74"));
            canvas.drawCircle(startX + 8f, legendY - 8f, 8f, dotPaint);
            canvas.drawText(maxLegend, startX + 24f, legendY, legendPaint);

            float x2 = startX + 24f + w1 + 52f;
            dotPaint.setColor(Color.parseColor("#7DD3FC"));
            canvas.drawCircle(x2 + 8f, legendY - 8f, 8f, dotPaint);
            canvas.drawText(minLegend, x2 + 24f, legendY, legendPaint);
        }

        // Clean 2-Column District Temperature Grid
        if (districts != null && !districts.isEmpty()) {
            int count = districts.size();
            int cols = 2;
            int rows = (int) Math.ceil(count / (double) cols);

            float gridTop = 438f;
            float gridBottom = 1236f;
            float availH = gridBottom - gridTop;

            float colGap = 24f;
            float rowGap = rows <= 4 ? 24f : (rows <= 6 ? 18f : 14f);
            float cardW = (CARD_W - 2 * PAD - colGap) / 2f;

            float idealMaxRowH = rows <= 3 ? 160f : (rows <= 5 ? 132f : 112f);
            float rawRowH = (availH - (rows - 1) * rowGap) / rows;
            float rowH = Math.min(rawRowH, idealMaxRowH);

            float totalGridH = rows * rowH + (rows - 1) * rowGap;
            float startY = gridTop + Math.max(0f, (availH - totalGridH) * 0.35f);

            float nameSize = rows >= 7 ? (isBn ? 29f : 26f) : (isBn ? 33f : 30f);
            float tempSize = rows >= 7 ? 30f : 34f;

            Paint namePaint = makePaint(Color.WHITE, nameSize, fontBold, Paint.Align.LEFT);
            Paint maxPaint = makePaint(Color.parseColor("#FDBA74"), tempSize, fontBold, Paint.Align.RIGHT);
            Paint sepPaint = makePaint(Color.parseColor("#88FFFFFF"), tempSize - 4f, fontRegular, Paint.Align.RIGHT);
            Paint minPaint = makePaint(Color.parseColor("#7DD3FC"), tempSize, fontBold, Paint.Align.RIGHT);
            Paint liveTempPaint = makePaint(Color.parseColor("#BAE6FD"), tempSize + 4f, fontBold, Paint.Align.RIGHT);

            for (int i = 0; i < count; i++) {
                BangladeshBatchWeatherClient.DistrictWeatherData d = districts.get(i);
                int r = i / cols;
                int c = i % cols;

                boolean isSoloLast = (count % 2 == 1) && (i == count - 1);
                float left = isSoloLast
                        ? (CARD_W - cardW) / 2f
                        : PAD + c * (cardW + colGap);
                float top = startY + r * (rowH + rowGap);
                RectF tile = new RectF(left, top, left + cardW, top + rowH);

                drawFrostedPanel(canvas, tile, 26f, Color.parseColor("#1FFFFFFF"), Color.parseColor("#38FFFFFF"));

                float baselineY = tile.centerY() - ((namePaint.descent() + namePaint.ascent()) / 2f);
                float rightEdge = tile.right - 26f;

                float reservedRightW;
                if (isLive) {
                    String liveStr = formatTempExactCard(d.currentTempC, prefs, isBn);
                    canvas.drawText(liveStr, rightEdge, baselineY, liveTempPaint);
                    reservedRightW = liveTempPaint.measureText(liveStr);
                } else {
                    String maxStr = formatTempShort(d.maxTempC, prefs, isBn);
                    String minStr = formatTempShort(d.minTempC, prefs, isBn);
                    canvas.drawText(minStr, rightEdge, baselineY, minPaint);
                    float minW = minPaint.measureText(minStr);
                    canvas.drawText(" / ", rightEdge - minW, baselineY, sepPaint);
                    float sepW = sepPaint.measureText(" / ");
                    canvas.drawText(maxStr, rightEdge - minW - sepW, baselineY, maxPaint);
                    float maxW = maxPaint.measureText(maxStr);
                    reservedRightW = minW + sepW + maxW;
                }

                float maxNameW = tile.width() - reservedRightW - 68f;
                String dName = ellipsizeToWidth(d.place.getDisplayName(isBn), namePaint, Math.max(120f, maxNameW));
                canvas.drawText(dName, tile.left + 26f, baselineY, namePaint);
            }
        }

        drawBrandFooter(canvas, fontRegular, isBn);
        return bmp;
    }

    // =========================================================================
    // SHARED PREMIUM GRAPHIC PRIMITIVES
    // =========================================================================

    private static void drawPremiumBackdrop(Canvas canvas, int[] colors, int accentGlowColor) {
        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        bgPaint.setShader(new LinearGradient(
                0f, 0f, CARD_W * 0.35f, CARD_H,
                colors, null, Shader.TileMode.CLAMP
        ));
        canvas.drawRect(0f, 0f, CARD_W, CARD_H, bgPaint);

        // Soft top-right atmospheric glow
        Paint glow1 = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow1.setShader(new RadialGradient(
                CARD_W * 0.88f, CARD_H * 0.14f, 440f,
                accentGlowColor, Color.TRANSPARENT, Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(CARD_W * 0.88f, CARD_H * 0.14f, 440f, glow1);

        // Soft bottom-left subtle glow
        Paint glow2 = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow2.setShader(new RadialGradient(
                CARD_W * 0.10f, CARD_H * 0.86f, 420f,
                Color.parseColor("#24FFFFFF"), Color.TRANSPARENT, Shader.TileMode.CLAMP
        ));
        canvas.drawCircle(CARD_W * 0.10f, CARD_H * 0.86f, 420f, glow2);

        // Subtle crisp outer inner-border frame for editorial magazine polish
        Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setColor(Color.parseColor("#26FFFFFF"));
        framePaint.setStrokeWidth(2.5f);
        canvas.drawRoundRect(new RectF(28f, 28f, CARD_W - 28f, CARD_H - 28f), 44f, 44f, framePaint);
    }

    /**
     * Balanced editorial masthead header:
     * - Left: Original Kaktarua WeatherBird emblem logo + single crisp brand lockup (no duplicate app icon)
     * - Right: Sleek frosted Live Status & Date badge to keep visual symmetry across the top bar
     */
    private static void drawBrandHeader(
            Context context,
            Canvas canvas,
            Typeface fontRegular,
            Typeface fontBold,
            Typeface fontLatinBold,
            boolean isBn,
            CardTempMode mode
    ) {
        float badgeTop = 58f;
        float kakH = 102f;
        float kakW = 114f;

        // --- LEFT: ORIGINAL KAKTARUA WEATHERBIRD EMBLEM + SINGLE BRAND LOCKUP ---
        RectF logoBadge = new RectF(PAD, badgeTop, PAD + kakW, badgeTop + kakH);
        drawFrostedPanel(canvas, logoBadge, 24f, Color.parseColor("#F8FFFFFF"), Color.parseColor("#99FFFFFF"));

        Drawable kaktaruaDrawable = ContextCompat.getDrawable(context, R.drawable.img_kaktarua_logo);
        if (kaktaruaDrawable != null) {
            float innerPad = 8f;
            float availW = logoBadge.width() - innerPad * 2f;
            float availH = logoBadge.height() - innerPad * 2f;
            int iw = Math.max(1, kaktaruaDrawable.getIntrinsicWidth());
            int ih = Math.max(1, kaktaruaDrawable.getIntrinsicHeight());
            float scale = Math.min(availW / iw, availH / ih);
            float drawW = iw * scale;
            float drawH = ih * scale;
            float dx = logoBadge.centerX() - drawW / 2f;
            float dy = logoBadge.centerY() - drawH / 2f;
            kaktaruaDrawable.setBounds(
                    Math.round(dx), Math.round(dy),
                    Math.round(dx + drawW), Math.round(dy + drawH)
            );
            kaktaruaDrawable.draw(canvas);
        }

        float textStartX = logoBadge.right + 20f;
        Paint brandTitle = makePaint(Color.WHITE, isBn ? 33f : 27f, fontBold, Paint.Align.LEFT);
        Paint brandSub = makePaint(Color.parseColor("#CBE7FF"), isBn ? 21f : 18.5f, isBn ? fontRegular : fontLatinBold, Paint.Align.LEFT);
        canvas.drawText(
                isBn ? "কাকতাড়ুয়া ওয়েদারবার্ড" : "KAKTARUA WEATHERBIRD",
                textStartX,
                badgeTop + 44f,
                brandTitle
        );
        canvas.drawText(
                isBn ? "আবহাওয়া বার্তা • বাংলাদেশ" : "WEATHER BULLETIN • BANGLADESH",
                textStartX,
                badgeTop + 78f,
                brandSub
        );

        // --- RIGHT: BALANCED FROSTED MODE STATUS & DATE PILL ---
        boolean isLive = (mode == CardTempMode.LIVE_CURRENT);
        String statusText = isLive
                ? (isBn ? "লাইভ আপডেট" : "LIVE UPDATE")
                : (isBn ? "২৪ ঘণ্টার রিপোর্ট" : "24H REPORT");
        String dateText = formatCompactHeaderDate(isBn);

        Paint livePaint = makePaint(Color.parseColor("#D8F3FF"), isBn ? 18.5f : 17.5f, fontBold, Paint.Align.LEFT);
        Paint datePaint = makePaint(Color.WHITE, isBn ? 23f : 22f, fontBold, Paint.Align.CENTER);

        float dotRadius = 5.5f;
        float dotGap = 9f;
        float liveRowW = (dotRadius * 2f) + dotGap + livePaint.measureText(statusText);
        float dateW = datePaint.measureText(dateText);
        float pillW = Math.max(226f, Math.min(312f, Math.max(liveRowW, dateW) + 52f));
        float pillH = 84f;
        float pillTop = logoBadge.centerY() - pillH / 2f;
        RectF rightPill = new RectF(CARD_W - PAD - pillW, pillTop, CARD_W - PAD, pillTop + pillH);
        drawFrostedPanel(canvas, rightPill, 24f, Color.parseColor("#22FFFFFF"), Color.parseColor("#4DFFFFFF"));

        // Mode dot + label centered horizontally on upper row of right pill
        float liveStartX = rightPill.centerX() - liveRowW / 2f;
        float dotCy = rightPill.top + 27f;
        Paint dotHalo = new Paint(Paint.ANTI_ALIAS_FLAG);
        dotHalo.setColor(isLive ? Color.parseColor("#4D4ADE80") : Color.parseColor("#4D38BDF8"));
        canvas.drawCircle(liveStartX + dotRadius, dotCy, dotRadius + 4f, dotHalo);

        Paint dotCore = new Paint(Paint.ANTI_ALIAS_FLAG);
        dotCore.setColor(isLive ? Color.parseColor("#4ADE80") : Color.parseColor("#38BDF8"));
        canvas.drawCircle(liveStartX + dotRadius, dotCy, dotRadius, dotCore);

        float liveBaseline = dotCy - ((livePaint.descent() + livePaint.ascent()) / 2f);
        canvas.drawText(statusText, liveStartX + (dotRadius * 2f) + dotGap, liveBaseline, livePaint);

        // Crisp date centered on lower row of right pill
        canvas.drawText(dateText, rightPill.centerX(), rightPill.bottom - 18f, datePaint);

        // Refined gradient masthead separator with subtle brand highlight bar on left
        Paint divider = new Paint(Paint.ANTI_ALIAS_FLAG);
        divider.setStrokeWidth(2f);
        divider.setShader(new LinearGradient(
                PAD, 184f, CARD_W - PAD, 184f,
                Color.parseColor("#66FFFFFF"), Color.parseColor("#24FFFFFF"),
                Shader.TileMode.CLAMP
        ));
        canvas.drawLine(PAD, 184f, CARD_W - PAD, 184f, divider);

        Paint accentBar = new Paint(Paint.ANTI_ALIAS_FLAG);
        accentBar.setColor(Color.parseColor("#AAFFFFFF"));
        canvas.drawRoundRect(new RectF(PAD, 182f, PAD + kakW, 186f), 2f, 2f, accentBar);
    }

    private static void drawCenterPill(
            Canvas canvas,
            String text,
            float centerY,
            int fillColor,
            int strokeColor,
            int textColor,
            Typeface tf,
            float textSize
    ) {
        Paint tp = makePaint(textColor, textSize, tf, Paint.Align.CENTER);
        float textW = tp.measureText(text);
        float pillW = Math.min(CARD_W - 2 * PAD, textW + 76f);
        float pillH = 60f;
        RectF r = new RectF((CARD_W - pillW) / 2f, centerY - pillH / 2f,
                (CARD_W + pillW) / 2f, centerY + pillH / 2f);
        drawFrostedPanel(canvas, r, 30f, fillColor, strokeColor);
        float baseY = r.centerY() - ((tp.descent() + tp.ascent()) / 2f);
        canvas.drawText(text, CARD_W / 2f, baseY, tp);
    }

    private static void drawTempStatTile(
            Canvas canvas,
            RectF rect,
            String label,
            String value,
            int accentColor,
            Typeface fontRegular,
            Typeface fontBold
    ) {
        drawFrostedPanel(canvas, rect, 28f, Color.parseColor("#1BFFFFFF"), Color.parseColor("#33FFFFFF"));

        // Accent vertical indicator pill on left
        Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        barPaint.setColor(accentColor);
        canvas.drawRoundRect(new RectF(rect.left + 22f, rect.top + 26f, rect.left + 32f, rect.bottom - 26f),
                5f, 5f, barPaint);

        Paint lblPaint = makePaint(Color.parseColor("#D6EAF8"), 23f, fontRegular, Paint.Align.LEFT);
        Paint valPaint = makePaint(Color.WHITE, 46f, fontBold, Paint.Align.LEFT);
        canvas.drawText(label, rect.left + 50f, rect.top + 46f, lblPaint);
        canvas.drawText(value, rect.left + 50f, rect.bottom - 24f, valPaint);
    }

    private static void drawMiniMetric(
            Canvas canvas,
            float centerX,
            float topY,
            String label,
            String value,
            Typeface fontRegular,
            Typeface fontBold
    ) {
        Paint lblPaint = makePaint(Color.parseColor("#BFDDF2"), 21f, fontRegular, Paint.Align.CENTER);
        Paint valPaint = makePaint(Color.WHITE, 30f, fontBold, Paint.Align.CENTER);
        canvas.drawText(label, centerX, topY + 36f, lblPaint);
        canvas.drawText(value, centerX, topY + 74f, valPaint);
    }

    private static void drawSummaryBox(
            Canvas canvas,
            RectF rect,
            String heading,
            String body,
            int headingColor,
            Typeface fontRegular,
            Typeface fontBold,
            boolean isBn
    ) {
        drawFrostedPanel(canvas, rect, 32f, Color.parseColor("#240A192F"), Color.parseColor("#3DFFFFFF"));

        Paint headPaint = makePaint(headingColor, isBn ? 25f : 22f, fontBold, Paint.Align.LEFT);
        canvas.drawText(heading, rect.left + 38f, rect.top + 46f, headPaint);

        TextPaint bodyPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        bodyPaint.setColor(Color.parseColor("#F8FAFC"));
        bodyPaint.setTypeface(fontRegular);
        bodyPaint.setTextSize(isBn ? 30f : 27f);

        int maxTextWidth = (int) (rect.width() - 76f);
        String safeBody = body != null ? body : "";
        StaticLayout layout = StaticLayout.Builder.obtain(safeBody, 0, safeBody.length(), bodyPaint, maxTextWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(10f, 1.0f)
                .setMaxLines(3)
                .build();

        canvas.save();
        canvas.translate(rect.left + 38f, rect.top + 66f);
        layout.draw(canvas);
        canvas.restore();
    }

    private static void drawBrandFooter(Canvas canvas, Typeface fontRegular, boolean isBn) {
        Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        linePaint.setColor(Color.parseColor("#24FFFFFF"));
        linePaint.setStrokeWidth(2f);
        canvas.drawLine(PAD, 1264f, CARD_W - PAD, 1264f, linePaint);

        String leftText = isBn ? "কাকতাড়ুয়া ওয়েদারবার্ড • কৃষকের বন্ধু" : "KAKTARUA WEATHERBIRD • Friend of Farmers";
        String rightText = isBn ? "kaktarua.org  •  বাংলাদেশ" : "kaktarua.org  •  Bangladesh";

        Paint leftPaint = makePaint(Color.parseColor("#B8D4E8"), 22f, fontRegular, Paint.Align.LEFT);
        Paint rightPaint = makePaint(Color.parseColor("#B8D4E8"), 22f, fontRegular, Paint.Align.RIGHT);
        canvas.drawText(leftText, PAD, 1304f, leftPaint);
        canvas.drawText(rightText, CARD_W - PAD, 1304f, rightPaint);
    }

    private static void drawFrostedPanel(Canvas canvas, RectF rect, float radius, int fillColor, int strokeColor) {
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(fillColor);
        canvas.drawRoundRect(rect, radius, radius, fill);

        Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setColor(strokeColor);
        stroke.setStrokeWidth(2f);
        canvas.drawRoundRect(rect, radius, radius, stroke);
    }

    // =========================================================================
    // TYPOGRAPHY & FORMATTING HELPERS
    // =========================================================================

    private static Typeface loadTypeface(Context context, boolean isBn, boolean bold) {
        try {
            Typeface base = ResourcesCompat.getFont(context,
                    isBn ? R.font.noto_sans_bengali : R.font.plus_jakarta_sans);
            if (base != null) {
                return bold ? Typeface.create(base, Typeface.BOLD) : base;
            }
        } catch (Exception ignored) {
        }
        return bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
    }

    private static Paint makePaint(int color, float sizePx, Typeface tf, Paint.Align align) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setTextSize(sizePx);
        p.setTypeface(tf);
        p.setTextAlign(align);
        return p;
    }

    private static String formatTempCard(double tempC, PreferencesManager prefs, boolean isBn) {
        String raw = WeatherFormatter.formatTemp(tempC, prefs);
        return isBn ? CardSummaryGenerator.toBanglaDigits(raw) : raw;
    }

    private static String formatTempShort(double tempC, PreferencesManager prefs, boolean isBn) {
        String raw = WeatherFormatter.formatTempNumber(tempC, prefs);
        return isBn ? CardSummaryGenerator.toBanglaDigits(raw) : raw;
    }

    private static String formatTempExactCard(double tempC, PreferencesManager prefs, boolean isBn) {
        boolean isF = "F".equalsIgnoreCase(prefs.getTempUnit());
        double val = isF ? (tempC * 9.0 / 5.0 + 32.0) : tempC;
        String raw = String.format(Locale.US, "%.1f°%s", val, isF ? "F" : "C");
        return isBn ? CardSummaryGenerator.toBanglaDigits(raw) : raw;
    }

    private static String formatTempExactShort(double tempC, PreferencesManager prefs, boolean isBn) {
        boolean isF = "F".equalsIgnoreCase(prefs.getTempUnit());
        double val = isF ? (tempC * 9.0 / 5.0 + 32.0) : tempC;
        String raw = String.format(Locale.US, "%.1f°", val);
        return isBn ? CardSummaryGenerator.toBanglaDigits(raw) : raw;
    }

    private static String formatNumber(String raw, boolean isBn) {
        return isBn ? CardSummaryGenerator.toBanglaDigits(raw) : raw;
    }

    private static String formatCompactHeaderDate(boolean isBn) {
        Date now = new Date();
        if (!isBn) {
            return new SimpleDateFormat("dd MMM yyyy", Locale.US).format(now);
        }
        String[] bnMonths = {
                "জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন",
                "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর"
        };
        Calendar cal = Calendar.getInstance();
        int day = cal.get(Calendar.DAY_OF_MONTH);
        int month = cal.get(Calendar.MONTH);
        int year = cal.get(Calendar.YEAR);
        return CardSummaryGenerator.toBanglaDigits(String.format(Locale.US, "%02d", day))
                + " " + bnMonths[month] + " "
                + CardSummaryGenerator.toBanglaDigits(String.valueOf(year));
    }

    private static String ellipsizeToWidth(String text, Paint paint, float maxWidth) {
        if (text == null) return "";
        if (paint.measureText(text) <= maxWidth) return text;
        String ellipsis = "…";
        int len = text.length();
        while (len > 1 && paint.measureText(text.substring(0, len) + ellipsis) > maxWidth) {
            len--;
        }
        return text.substring(0, len) + ellipsis;
    }
}
