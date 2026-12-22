package com.example.ui.forecast;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.WeatherFormatter;
import com.example.ui.home.HomeForecastViews;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * International-standard expandable daily forecast adapter with proportional temperature
 * gradient bars, rain probability indicators, and inline sunrise/sunset/UV/wind details.
 */
public class ForecastDailyProAdapter extends RecyclerView.Adapter<ForecastDailyProAdapter.VH> {

    private List<WeatherSnapshot.DailyPoint> items = new ArrayList<>();
    private final PreferencesManager prefs;
    private double weekMin = 15.0;
    private double weekMax = 35.0;
    private int expandedPosition = 0;

    public ForecastDailyProAdapter(PreferencesManager prefs) {
        this.prefs = prefs;
    }

    public void submit(@Nullable List<WeatherSnapshot.DailyPoint> list) {
        this.items = list != null ? list : new ArrayList<>();
        weekMin = Double.MAX_VALUE;
        weekMax = -Double.MAX_VALUE;
        for (WeatherSnapshot.DailyPoint d : items) {
            if (d.minTempC < weekMin) weekMin = d.minTempC;
            if (d.maxTempC > weekMax) weekMax = d.maxTempC;
        }
        if (items.isEmpty()) {
            weekMin = 15.0;
            weekMax = 35.0;
        }
        if (expandedPosition >= items.size()) {
            expandedPosition = items.isEmpty() ? -1 : 0;
        }
        notifyDataSetChanged();
    }

    public void expandPosition(int pos) {
        if (pos < 0 || pos >= items.size()) return;
        int prev = expandedPosition;
        expandedPosition = pos;
        if (prev >= 0 && prev < items.size()) notifyItemChanged(prev);
        notifyItemChanged(expandedPosition);
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_forecast_daily_pro, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int pos) {
        WeatherSnapshot.DailyPoint d = items.get(pos);
        Context ctx = h.itemView.getContext();
        boolean isBn = prefs.isBengali();
        boolean expanded = (pos == expandedPosition);

        h.tvDay.setText(formatFriendlyDay(ctx, d.isoDate, pos, isBn));
        h.tvCond.setText(WeatherFormatter.weatherDescription(d.weatherCode, isBn));
        h.imgIcon.setImageResource(WeatherFormatter.weatherIconRes(d.weatherCode));
        h.tvRain.setText(d.rainProbabilityMax > 0 ? d.rainProbabilityMax + "%" : "0%");
        h.tvRain.setAlpha(d.rainProbabilityMax > 0 ? 1f : 0.45f);

        h.tvMin.setText(WeatherFormatter.formatTempNumber(d.minTempC, prefs));
        h.tvMax.setText(WeatherFormatter.formatTempNumber(d.maxTempC, prefs));
        h.rangeBar.setRange(weekMin, weekMax, d.minTempC, d.maxTempC);

        h.imgChevron.setRotation(expanded ? 180f : 0f);
        h.layoutExpand.setVisibility(expanded ? View.VISIBLE : View.GONE);

        if (expanded) {
            h.tvExpWind.setText((isBn ? "বাতাস: " : "Wind: ")
                    + WeatherFormatter.formatWind(d.windSpeedMaxKmh, prefs));
            h.tvExpPrecip.setText((isBn ? "বৃষ্টিপাত: " : "Rain: ")
                    + String.format(Locale.US, "%.1f mm (%d%%)", d.precipitationSumMm, d.rainProbabilityMax));
            h.tvExpUv.setText((isBn ? "ইউভি: " : "UV Max: ")
                    + String.format(Locale.US, "%.1f", d.uvIndexMax));
            String rise = WeatherFormatter.formatIsoTime(d.sunrise, prefs);
            String set = WeatherFormatter.formatIsoTime(d.sunset, prefs);
            h.tvExpSun.setText((isBn ? "সূর্য: " : "Sun: ") + rise + " – " + set);
            h.tvUncertainty.setVisibility(d.extendedUncertain ? View.VISIBLE : View.GONE);
        }

        h.divider.setVisibility(pos == items.size() - 1 ? View.GONE : View.VISIBLE);

        h.rowMain.setOnClickListener(v -> {
            int adapterPos = h.getBindingAdapterPosition();
            if (adapterPos == RecyclerView.NO_POSITION) return;
            int prev = expandedPosition;
            expandedPosition = (expandedPosition == adapterPos) ? -1 : adapterPos;
            if (prev >= 0 && prev < items.size()) notifyItemChanged(prev);
            if (expandedPosition >= 0 && expandedPosition < items.size()) notifyItemChanged(expandedPosition);
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private String formatFriendlyDay(Context ctx, String isoDate, int pos, boolean isBn) {
        if (pos == 0) return ctx.getString(R.string.home_today_label);
        if (pos == 1) return ctx.getString(R.string.home_tomorrow_label);
        if (isoDate == null || isoDate.length() < 10) return isoDate != null ? isoDate : "";
        try {
            Date date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(isoDate);
            if (date != null) {
                Calendar cal = Calendar.getInstance();
                cal.setTime(date);
                int dow = cal.get(Calendar.DAY_OF_WEEK);
                int day = cal.get(Calendar.DAY_OF_MONTH);
                if (isBn) {
                    String[] bnDays = {"", "রবিবার", "সোমবার", "মঙ্গলবার", "বুধবার", "বৃহস্পতিবার", "শুক্রবার", "শনিবার"};
                    return bnDays[dow] + ", " + com.example.domain.CardSummaryGenerator.toBanglaDigits(String.valueOf(day));
                } else {
                    return new SimpleDateFormat("EEE, dd MMM", Locale.US).format(date);
                }
            }
        } catch (Exception ignored) {
        }
        return isoDate;
    }

    static final class VH extends RecyclerView.ViewHolder {
        final View rowMain, layoutExpand, divider;
        final TextView tvDay, tvCond, tvRain, tvMin, tvMax;
        final TextView tvExpWind, tvExpPrecip, tvExpUv, tvExpSun, tvUncertainty;
        final ImageView imgIcon, imgChevron;
        final TempRangeBarView rangeBar;

        VH(@NonNull View v) {
            super(v);
            rowMain = v.findViewById(R.id.row_daily_main);
            layoutExpand = v.findViewById(R.id.layout_pro_expand);
            divider = v.findViewById(R.id.divider_pro);
            tvDay = v.findViewById(R.id.tv_pro_day);
            tvCond = v.findViewById(R.id.tv_pro_cond);
            tvRain = v.findViewById(R.id.tv_pro_rain);
            tvMin = v.findViewById(R.id.tv_pro_min);
            tvMax = v.findViewById(R.id.tv_pro_max);
            tvExpWind = v.findViewById(R.id.tv_pro_exp_wind);
            tvExpPrecip = v.findViewById(R.id.tv_pro_exp_precip);
            tvExpUv = v.findViewById(R.id.tv_pro_exp_uv);
            tvExpSun = v.findViewById(R.id.tv_pro_exp_sun);
            tvUncertainty = v.findViewById(R.id.tv_pro_uncertainty);
            imgIcon = v.findViewById(R.id.img_pro_icon);
            imgChevron = v.findViewById(R.id.img_pro_chevron);
            rangeBar = v.findViewById(R.id.view_temp_range_bar);
        }
    }
}
