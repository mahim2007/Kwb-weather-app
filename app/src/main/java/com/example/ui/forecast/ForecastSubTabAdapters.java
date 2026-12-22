package com.example.ui.forecast;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.CardSummaryGenerator;
import com.example.domain.WeatherFormatter;
import com.example.domain.WeatherSummaryEngine;
import com.example.ui.home.HomeForecastViews;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * International-standard RecyclerView adapters for Forecast sub-tabs:
 * - HourlyProAdapter (Next 24 Hours)
 * - HistoricalProAdapter (Past 7 Days with TempRangeBarView)
 * - OutdoorProAdapter (24h Suitability Index with color-coded LinearProgressIndicator)
 */
public final class ForecastSubTabAdapters {

    private ForecastSubTabAdapters() {}

    // =========================================================================
    // 1. HOURLY (24H) PRO ADAPTER
    // =========================================================================

    public static final class HourlyProAdapter extends RecyclerView.Adapter<HourlyProAdapter.VH> {
        private List<WeatherSnapshot.HourlyPoint> items = new ArrayList<>();
        private final PreferencesManager prefs;

        public HourlyProAdapter(PreferencesManager prefs) {
            this.prefs = prefs;
        }

        public void submit(@Nullable List<WeatherSnapshot.HourlyPoint> list) {
            this.items = list != null ? list : new ArrayList<>();
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_forecast_hourly_pro, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            WeatherSnapshot.HourlyPoint p = items.get(pos);
            Context ctx = h.itemView.getContext();
            boolean isBn = prefs.isBengali();

            h.imgIcon.setImageResource(HomeForecastViews.iconResForHour(p.weatherCode, p.isoTime));
            h.tvTime.setText(pos == 0
                    ? ctx.getString(R.string.home_now_label)
                    : WeatherFormatter.formatIsoTime(p.isoTime, prefs));
            h.tvDayTag.setText(formatShortDateTag(p.isoTime));
            h.tvCond.setText(WeatherFormatter.weatherDescription(p.weatherCode, isBn));
            h.tvTemp.setText(WeatherFormatter.formatTemp(p.temperatureC, prefs));

            String rainLabel = (isBn ? "বৃষ্টি " : "Rain ") + p.rainProbability + "%";
            if (p.precipitationMm > 0.05) {
                rainLabel += String.format(Locale.US, " (%.1fmm)", p.precipitationMm);
            }
            h.tvRainPill.setText(rainLabel);
            if (p.rainProbability >= 50) {
                h.tvRainPill.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.severity_warning_bg)));
                h.tvRainPill.setTextColor(ContextCompat.getColor(ctx, R.color.severity_warning_text));
            } else if (p.rainProbability >= 20) {
                h.tvRainPill.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.md_primary_container)));
                h.tvRainPill.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_primary_container));
            } else {
                h.tvRainPill.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.md_surface_variant)));
                h.tvRainPill.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_surface_variant));
            }

            h.tvWind.setText(WeatherFormatter.formatWind(p.windSpeedKmh, prefs));
            h.tvHumidity.setText(p.humidity + "%");
            h.tvUv.setText(String.format(Locale.US, "%.1f", p.uvIndex));
            h.tvVis.setText(String.format(Locale.US, "%.1f km", p.visibilityKm));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        private static String formatShortDateTag(@Nullable String isoTime) {
            if (isoTime == null || isoTime.length() < 10) return "";
            try {
                Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(isoTime.substring(0, 10));
                if (d != null) return new SimpleDateFormat("dd MMM", Locale.US).format(d);
            } catch (Exception ignored) {
            }
            return isoTime.substring(5, 10);
        }

        static final class VH extends RecyclerView.ViewHolder {
            final ImageView imgIcon;
            final TextView tvTime, tvDayTag, tvCond, tvTemp, tvRainPill;
            final TextView tvWind, tvHumidity, tvUv, tvVis;

            VH(@NonNull View v) {
                super(v);
                imgIcon = v.findViewById(R.id.img_hr_icon);
                tvTime = v.findViewById(R.id.tv_hr_time);
                tvDayTag = v.findViewById(R.id.tv_hr_day_tag);
                tvCond = v.findViewById(R.id.tv_hr_condition);
                tvTemp = v.findViewById(R.id.tv_hr_temp);
                tvRainPill = v.findViewById(R.id.tv_hr_rain_pill);
                tvWind = v.findViewById(R.id.tv_hr_wind);
                tvHumidity = v.findViewById(R.id.tv_hr_humidity);
                tvUv = v.findViewById(R.id.tv_hr_uv);
                tvVis = v.findViewById(R.id.tv_hr_vis);
            }
        }
    }

    // =========================================================================
    // 2. HISTORICAL ARCHIVE PRO ADAPTER
    // =========================================================================

    public static final class HistoricalDayItem {
        public final String isoDate;
        public final int weatherCode;
        public final double maxTempC;
        public final double minTempC;
        public final double precipMm;

        public HistoricalDayItem(String isoDate, int weatherCode, double maxTempC, double minTempC, double precipMm) {
            this.isoDate = isoDate;
            this.weatherCode = weatherCode;
            this.maxTempC = maxTempC;
            this.minTempC = minTempC;
            this.precipMm = precipMm;
        }
    }

    public static final class HistoricalProAdapter extends RecyclerView.Adapter<HistoricalProAdapter.VH> {
        private List<HistoricalDayItem> items = new ArrayList<>();
        private final PreferencesManager prefs;
        private double periodMin = 15.0;
        private double periodMax = 35.0;

        public HistoricalProAdapter(PreferencesManager prefs) {
            this.prefs = prefs;
        }

        public void submit(@Nullable List<HistoricalDayItem> list) {
            this.items = list != null ? list : new ArrayList<>();
            periodMin = Double.MAX_VALUE;
            periodMax = -Double.MAX_VALUE;
            for (HistoricalDayItem d : items) {
                if (d.minTempC < periodMin) periodMin = d.minTempC;
                if (d.maxTempC > periodMax) periodMax = d.maxTempC;
            }
            if (items.isEmpty()) {
                periodMin = 15.0;
                periodMax = 35.0;
            }
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_forecast_history_pro, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            HistoricalDayItem d = items.get(pos);
            Context ctx = h.itemView.getContext();
            boolean isBn = prefs.isBengali();

            h.imgIcon.setImageResource(WeatherFormatter.weatherIconRes(d.weatherCode));
            h.tvDay.setText(formatArchiveDate(d.isoDate, isBn));
            h.tvCond.setText(WeatherFormatter.weatherDescription(d.weatherCode, isBn));
            h.tvMin.setText(WeatherFormatter.formatTempNumber(d.minTempC, prefs));
            h.tvMax.setText(WeatherFormatter.formatTempNumber(d.maxTempC, prefs));
            h.rangeBar.setRange(periodMin, periodMax, d.minTempC, d.maxTempC);

            String rainStr = String.format(Locale.US, "%.1f mm", d.precipMm);
            h.tvRainPill.setText(rainStr);
            if (d.precipMm >= 5.0) {
                h.tvRainPill.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.md_primary_container)));
                h.tvRainPill.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_primary_container));
            } else {
                h.tvRainPill.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.md_surface_variant)));
                h.tvRainPill.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_surface_variant));
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        private static String formatArchiveDate(@Nullable String isoDate, boolean isBn) {
            if (isoDate == null || isoDate.length() < 10) return isoDate != null ? isoDate : "--";
            try {
                Date date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(isoDate);
                if (date != null) {
                    if (isBn) {
                        Calendar cal = Calendar.getInstance();
                        cal.setTime(date);
                        String[] bnDays = {"", "রবিবার", "সোমবার", "মঙ্গলবার", "বুধবার", "বৃহস্পতিবার", "শুক্রবার", "শনিবার"};
                        String dStr = CardSummaryGenerator.toBanglaDigits(new SimpleDateFormat("dd", Locale.US).format(date));
                        String mStr = new SimpleDateFormat("MMM", Locale.US).format(date);
                        return bnDays[cal.get(Calendar.DAY_OF_WEEK)] + ", " + dStr + " " + mStr;
                    }
                    return new SimpleDateFormat("EEE, dd MMM yyyy", Locale.US).format(date);
                }
            } catch (Exception ignored) {
            }
            return isoDate;
        }

        static final class VH extends RecyclerView.ViewHolder {
            final ImageView imgIcon;
            final TextView tvDay, tvCond, tvRainPill, tvMin, tvMax;
            final TempRangeBarView rangeBar;

            VH(@NonNull View v) {
                super(v);
                imgIcon = v.findViewById(R.id.img_hist_icon);
                tvDay = v.findViewById(R.id.tv_hist_day);
                tvCond = v.findViewById(R.id.tv_hist_condition);
                tvRainPill = v.findViewById(R.id.tv_hist_rain_pill);
                tvMin = v.findViewById(R.id.tv_hist_min);
                tvMax = v.findViewById(R.id.tv_hist_max);
                rangeBar = v.findViewById(R.id.view_hist_range);
            }
        }
    }

    // =========================================================================
    // 3. OUTDOOR PLANNER PRO ADAPTER
    // =========================================================================

    public static final class OutdoorProAdapter extends RecyclerView.Adapter<OutdoorProAdapter.VH> {
        private List<WeatherSummaryEngine.OutdoorSlot> items = new ArrayList<>();
        private final PreferencesManager prefs;

        public OutdoorProAdapter(PreferencesManager prefs) {
            this.prefs = prefs;
        }

        public void submit(@Nullable List<WeatherSummaryEngine.OutdoorSlot> list) {
            this.items = list != null ? list : new ArrayList<>();
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_forecast_outdoor_pro, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            WeatherSummaryEngine.OutdoorSlot slot = items.get(pos);
            Context ctx = h.itemView.getContext();
            boolean isBn = prefs.isBengali();

            h.imgIcon.setImageResource(HomeForecastViews.iconResForHour(slot.weatherCode, slot.isoTime));
            h.tvTime.setText(slot.timeLabel);
            h.tvRating.setText(slot.rating);
            h.tvScore.setText(String.valueOf(slot.score));
            h.progress.setProgress(slot.score);

            int bgColor;
            int fgColor;
            if (slot.score >= 75) {
                bgColor = ContextCompat.getColor(ctx, R.color.severity_info_bg);
                fgColor = ContextCompat.getColor(ctx, R.color.severity_info_text);
            } else if (slot.score >= 50) {
                bgColor = ContextCompat.getColor(ctx, R.color.severity_advisory_bg);
                fgColor = ContextCompat.getColor(ctx, R.color.severity_advisory_text);
            } else {
                bgColor = ContextCompat.getColor(ctx, R.color.severity_emergency_bg);
                fgColor = ContextCompat.getColor(ctx, R.color.severity_emergency_text);
            }

            h.tvRating.setBackgroundTintList(ColorStateList.valueOf(bgColor));
            h.tvRating.setTextColor(fgColor);
            h.tvScore.setTextColor(fgColor);
            h.progress.setIndicatorColor(fgColor);
            h.progress.setTrackColor(ContextCompat.getColor(ctx, R.color.home_vertical_divider));

            h.tvTemp.setText(WeatherFormatter.formatTemp(slot.temperatureC, prefs));
            h.tvRain.setText((isBn ? "বৃষ্টি " : "Rain ") + slot.rainProbability + "%");
            h.tvUv.setText("UV " + String.format(Locale.US, "%.1f", slot.uvIndex));
            h.tvWind.setText(WeatherFormatter.formatWind(slot.windSpeedKmh, prefs));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final ImageView imgIcon;
            final TextView tvTime, tvRating, tvScore;
            final LinearProgressIndicator progress;
            final TextView tvTemp, tvRain, tvUv, tvWind;

            VH(@NonNull View v) {
                super(v);
                imgIcon = v.findViewById(R.id.img_out_icon);
                tvTime = v.findViewById(R.id.tv_out_time);
                tvRating = v.findViewById(R.id.tv_out_rating_badge);
                tvScore = v.findViewById(R.id.tv_out_score);
                progress = v.findViewById(R.id.progress_out_score);
                tvTemp = v.findViewById(R.id.tv_out_temp);
                tvRain = v.findViewById(R.id.tv_out_rain);
                tvUv = v.findViewById(R.id.tv_out_uv);
                tvWind = v.findViewById(R.id.tv_out_wind);
            }
        }
    }
}
