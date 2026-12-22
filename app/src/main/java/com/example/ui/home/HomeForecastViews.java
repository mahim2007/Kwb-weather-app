package com.example.ui.home;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.WeatherFormatter;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reusable WeatherBird UI helpers shared across Home and Forecast screens:
 * - Clean vertical-divider hourly forecast adapter with 12h AM/PM labels & night moon icons
 * - Compact 7-day equal-width column strip with Today highlight pill
 * - Universal Emergency Alert resolver with deterministic update-tracking signatures
 */
public final class HomeForecastViews {

    private HomeForecastViews() {}

    public static final class UniversalAlert {
        public final String signature;
        public final String title;
        public final String message;
        @Nullable public final CloudModels.WeatherAlertItem cloudAlert;
        @NonNull public final CloudModels.WeatherAlertItem detailItem;

        UniversalAlert(String signature,
                       String title,
                       String message,
                       @Nullable CloudModels.WeatherAlertItem cloudAlert,
                       @NonNull CloudModels.WeatherAlertItem detailItem) {
            this.signature = signature;
            this.title = title;
            this.message = message;
            this.cloudAlert = cloudAlert;
            this.detailItem = detailItem;
        }
    }

    private static String safe(@Nullable String v) {
        return v == null ? "" : v.trim();
    }

    private static CloudModels.WeatherAlertItem createLiveDetailItem(String id,
                                                                     String title,
                                                                     String alertType,
                                                                     String severity,
                                                                     String location,
                                                                     String description,
                                                                     String expectedImpact,
                                                                     String recommendedActions,
                                                                     double lat,
                                                                     double lon) {
        CloudModels.WeatherAlertItem item = new CloudModels.WeatherAlertItem();
        item.id = id;
        item.title = title;
        item.alertType = alertType;
        item.severity = severity;
        item.location = location;
        item.description = description;
        item.expectedImpact = expectedImpact;
        item.recommendedActions = recommendedActions;
        item.source = "Kaktarua Weather Network";
        item.publishedBy = "Kaktarua Live Monitor";
        item.expiresAtText = "Live";
        item.status = "ACTIVE";
        item.automated = true;
        item.latitude = lat;
        item.longitude = lon;
        return item;
    }

    /**
     * Canonical stable key for an alert so live metric fluctuations (e.g. AQI 162 -> 165)
     * never treat the same alert as a brand-new duplicate notification or unread item.
     */
    @NonNull
    public static String alertKey(@Nullable CloudModels.WeatherAlertItem a) {
        if (a == null) return "";
        if (!a.automated) {
            String id = safe(a.id);
            if (!id.isEmpty()) return "CLOUD|" + id;
            return "CLOUD|" + safe(a.alertType).toUpperCase(Locale.US) + "|" + safe(a.title);
        }
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        String stableId = !safe(a.id).isEmpty()
                ? safe(a.id).toLowerCase(Locale.US)
                : safe(a.alertType).toLowerCase(Locale.US);
        String sev = safe(a.severity).toUpperCase(Locale.US);
        return "AUTO|" + today + "|" + stableId + "|" + sev;
    }

    /**
     * Produces the deduplicated, severity-sorted master list of active Official + Automated alerts.
     */
    @NonNull
    public static List<CloudModels.WeatherAlertItem> mergeActiveAlerts(
            @Nullable WeatherSnapshot s,
            @Nullable List<CloudModels.WeatherAlertItem> cloudAlerts,
            boolean isBn) {
        java.util.Map<String, CloudModels.WeatherAlertItem> dedup = new java.util.LinkedHashMap<>();
        if (cloudAlerts != null) {
            for (CloudModels.WeatherAlertItem a : cloudAlerts) {
                if (a == null || a.automated) continue;
                String key = alertKey(a);
                if (!key.isEmpty()) dedup.put(key, a);
            }
        }
        List<CloudModels.WeatherAlertItem> autoList = com.example.domain.AutomatedAlertEngine.evaluate(s, isBn);
        for (CloudModels.WeatherAlertItem a : autoList) {
            String key = alertKey(a);
            if (!key.isEmpty()) dedup.putIfAbsent(key, a);
        }
        List<CloudModels.WeatherAlertItem> all = new ArrayList<>(dedup.values());
        all.sort((a, b) -> {
            if (a.automated != b.automated) return a.automated ? 1 : -1;
            return Integer.compare(
                    com.example.domain.AutomatedAlertEngine.severityRank(a.severity),
                    com.example.domain.AutomatedAlertEngine.severityRank(b.severity));
        });
        return all;
    }

    /**
     * Resolves the highest-priority UNREAD alert banner for the Home screen.
     * Once read, an alert is never resurfaced on the Home banner a second time.
     */
    @Nullable
    public static UniversalAlert resolveUniversalAlert(@NonNull Context ctx,
                                                       @Nullable WeatherSnapshot s,
                                                       @Nullable List<CloudModels.WeatherAlertItem> cloudAlerts,
                                                       boolean isBn) {
        PreferencesManager prefs = new PreferencesManager(ctx);
        List<CloudModels.WeatherAlertItem> active = mergeActiveAlerts(s, cloudAlerts, isBn);
        List<CloudModels.WeatherAlertItem> unread = new ArrayList<>();
        for (CloudModels.WeatherAlertItem a : active) {
            if (!prefs.isAlertRead(alertKey(a))) {
                unread.add(a);
            }
        }
        if (unread.isEmpty()) return null;

        CloudModels.WeatherAlertItem top = unread.get(0);
        int extraCount = unread.size() - 1;
        String title = !safe(top.title).isEmpty()
                ? safe(top.title)
                : ctx.getString(R.string.wb_emergency_banner_title);
        String desc = safe(top.description);
        if (extraCount > 0) {
            desc = desc + (isBn
                    ? " (+আরও " + com.example.domain.CardSummaryGenerator.toBanglaDigits(String.valueOf(extraCount)) + "টি নতুন সতর্কতা)"
                    : " (+" + extraCount + " more unread alert" + (extraCount > 1 ? "s" : "") + ")");
        }
        String key = alertKey(top);
        return new UniversalAlert(key, title, desc, top.automated ? null : top, top);
    }

    public static int computeUnreadAlertCount(@NonNull Context ctx,
                                              @Nullable WeatherSnapshot s,
                                              @Nullable List<CloudModels.WeatherAlertItem> cloudAlerts,
                                              @NonNull PreferencesManager prefs) {
        boolean isBn = prefs.isBengali();
        List<CloudModels.WeatherAlertItem> active = mergeActiveAlerts(s, cloudAlerts, isBn);
        int unread = 0;
        for (CloudModels.WeatherAlertItem a : active) {
            if (!prefs.isAlertRead(alertKey(a))) {
                unread++;
            }
        }
        return unread;
    }

    public static void markAllCurrentAlertsSeen(@NonNull Context ctx,
                                                @Nullable WeatherSnapshot s,
                                                @Nullable List<CloudModels.WeatherAlertItem> cloudAlerts,
                                                @NonNull PreferencesManager prefs) {
        boolean isBn = prefs.isBengali();
        List<CloudModels.WeatherAlertItem> active = mergeActiveAlerts(s, cloudAlerts, isBn);
        List<String> keys = new ArrayList<>();
        for (CloudModels.WeatherAlertItem a : active) {
            String k = alertKey(a);
            if (!k.isEmpty()) keys.add(k);
        }
        prefs.markAlertsRead(keys);
    }

    public static String formatShortClock12h(long millis) {
        if (millis <= 0L) return "--:--";
        return new SimpleDateFormat("hh:mm a", Locale.US).format(new Date(millis));
    }

    public static String formatIsoHour12h(@Nullable String isoTime) {
        if (isoTime == null || isoTime.length() < 16) return "--";
        try {
            int hour24 = Integer.parseInt(isoTime.substring(11, 13));
            if (hour24 == 0) return "12 AM";
            if (hour24 < 12) return hour24 + " AM";
            if (hour24 == 12) return "12 PM";
            return (hour24 - 12) + " PM";
        } catch (Exception ignored) {
            return WeatherFormatter.formatIsoHour(isoTime);
        }
    }

    public static int iconResForHour(int wmoCode, @Nullable String isoTime) {
        boolean isNight = false;
        if (isoTime != null && isoTime.length() >= 13) {
            try {
                int hour = Integer.parseInt(isoTime.substring(11, 13));
                isNight = (hour < 6 || hour >= 18);
            } catch (Exception ignored) {
            }
        }
        if (isNight && (wmoCode == 0 || wmoCode == 1)) {
            return R.drawable.ic_weather_moon;
        }
        return WeatherFormatter.weatherIconRes(wmoCode);
    }

    public static final class HomeHourlyAdapter extends RecyclerView.Adapter<HomeHourlyAdapter.VH> {
        private List<WeatherSnapshot.HourlyPoint> items = new ArrayList<>();
        private final PreferencesManager prefs;

        public HomeHourlyAdapter(PreferencesManager prefs) {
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
                    .inflate(R.layout.item_home_hourly_column, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            WeatherSnapshot.HourlyPoint p = items.get(pos);
            boolean isNow = (pos == 0);
            h.tvTime.setText(isNow
                    ? h.itemView.getContext().getString(R.string.home_now_label)
                    : WeatherFormatter.formatIsoHourShort(p.isoTime, prefs));
            h.imgIcon.setImageResource(iconResForHour(p.weatherCode, p.isoTime));
            h.tvTemp.setText(WeatherFormatter.formatTempNumber(p.temperatureC, prefs));
            h.divider.setVisibility(pos == items.size() - 1 ? View.GONE : View.VISIBLE);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final TextView tvTime, tvTemp;
            final ImageView imgIcon;
            final View divider;

            VH(@NonNull View itemView) {
                super(itemView);
                tvTime = itemView.findViewById(R.id.tv_home_hour_time);
                imgIcon = itemView.findViewById(R.id.img_home_hour_icon);
                tvTemp = itemView.findViewById(R.id.tv_home_hour_temp);
                divider = itemView.findViewById(R.id.divider_home_hour);
            }
        }
    }

    public interface OnDayColumnClickListener {
        void onDayClick(int dayIndex);
    }

    /**
     * Populates the compact 7-column equal-width forecast strip (used on Forecast Overview).
     */
    public static void populateSevenDayGrid(@NonNull LinearLayout container,
                                            @Nullable List<WeatherSnapshot.DailyPoint> days,
                                            @NonNull PreferencesManager prefs,
                                            int selectedIndex,
                                            @Nullable OnDayColumnClickListener onDayClick) {
        container.removeAllViews();
        if (days == null || days.isEmpty()) return;

        Context ctx = container.getContext();
        boolean isBn = prefs.isBengali();
        int count = Math.min(7, days.size());
        float density = ctx.getResources().getDisplayMetrics().density;

        int dividerColor = ContextCompat.getColor(ctx, R.color.home_vertical_divider);
        int dayPrimaryColor = ContextCompat.getColor(ctx, R.color.home_brand_title);
        int daySubColor = ContextCompat.getColor(ctx, R.color.md_on_surface_variant);
        int tempColor = ContextCompat.getColor(ctx, R.color.md_on_surface);
        int activeTempTextColor = ContextCompat.getColor(ctx, R.color.home_day_active_pill_text);

        for (int i = 0; i < count; i++) {
            final int idx = i;
            WeatherSnapshot.DailyPoint d = days.get(i);
            boolean isToday = (i == 0);
            boolean isHighlighted = (i == selectedIndex);

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setClickable(true);
            col.setFocusable(true);
            col.setPadding((int) (2 * density), (int) (4 * density), (int) (2 * density), (int) (4 * density));
            col.setOnClickListener(v -> {
                if (onDayClick != null) onDayClick.onDayClick(idx);
            });

            LinearLayout.LayoutParams colParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            col.setLayoutParams(colParams);

            String[] labels = resolveCompactDayLabels(ctx, d.isoDate, isToday, isBn);

            TextView tvTop = new TextView(ctx);
            tvTop.setText(labels[0]);
            tvTop.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvTop.setTypeface(null, Typeface.BOLD);
            tvTop.setTextColor(dayPrimaryColor);
            tvTop.setMaxLines(1);
            tvTop.setGravity(Gravity.CENTER);
            col.addView(tvTop);

            TextView tvSub = new TextView(ctx);
            tvSub.setText(labels[1]);
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            tvSub.setTextColor(isHighlighted ? dayPrimaryColor : daySubColor);
            tvSub.setMaxLines(1);
            tvSub.setGravity(Gravity.CENTER);
            col.addView(tvSub);

            ImageView icon = new ImageView(ctx);
            int iconSize = (int) (26 * density);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSize, iconSize);
            iconLp.topMargin = (int) (6 * density);
            iconLp.bottomMargin = (int) (6 * density);
            icon.setLayoutParams(iconLp);
            icon.setImageResource(WeatherFormatter.weatherIconRes(d.weatherCode));
            icon.setContentDescription(labels[0]);
            col.addView(icon);

            TextView tvHiLo = new TextView(ctx);
            String hiLoText = WeatherFormatter.formatTempNumber(d.maxTempC, prefs)
                    + "/" + WeatherFormatter.formatTempNumber(d.minTempC, prefs);
            tvHiLo.setText(hiLoText);
            tvHiLo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            tvHiLo.setTypeface(null, Typeface.BOLD);
            tvHiLo.setMaxLines(1);
            tvHiLo.setGravity(Gravity.CENTER);
            if (isHighlighted) {
                tvHiLo.setBackgroundResource(R.drawable.bg_day_active_pill);
                tvHiLo.setTextColor(activeTempTextColor);
                tvHiLo.setPadding((int) (4 * density), (int) (2 * density), (int) (4 * density), (int) (2 * density));
            } else {
                tvHiLo.setTextColor(tempColor);
                tvHiLo.setPadding(0, (int) (2 * density), 0, (int) (2 * density));
            }
            col.addView(tvHiLo);

            container.addView(col);

            if (i < count - 1) {
                View divider = new View(ctx);
                LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                        Math.max(1, (int) density), (int) (74 * density));
                divLp.gravity = Gravity.CENTER_VERTICAL;
                divider.setLayoutParams(divLp);
                divider.setBackgroundColor(dividerColor);
                container.addView(divider);
            }
        }
    }

    private static String[] resolveCompactDayLabels(@NonNull Context ctx,
                                                    @Nullable String isoDate,
                                                    boolean isToday,
                                                    boolean isBn) {
        String shortWeekday = "";
        String dayNum = "";
        if (isoDate != null && isoDate.length() >= 10) {
            try {
                Date date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(isoDate);
                if (date != null) {
                    Calendar cal = Calendar.getInstance();
                    cal.setTime(date);
                    int dow = cal.get(Calendar.DAY_OF_WEEK);
                    int dom = cal.get(Calendar.DAY_OF_MONTH);
                    if (isBn) {
                        String[] bnShort = {"", "রবি", "সোম", "মঙ্গল", "বুধ", "বৃহঃ", "শুক্র", "শনি"};
                        shortWeekday = bnShort[dow];
                        dayNum = com.example.domain.CardSummaryGenerator.toBanglaDigits(String.valueOf(dom));
                    } else {
                        shortWeekday = new SimpleDateFormat("EEE", Locale.US).format(date);
                        dayNum = String.valueOf(dom);
                    }
                }
            } catch (Exception ignored) {
            }
        }

        if (isToday) {
            return new String[]{
                    ctx.getString(R.string.home_today_label),
                    !shortWeekday.isEmpty() ? shortWeekday : dayNum
            };
        }
        return new String[]{
                !shortWeekday.isEmpty() ? shortWeekday : "--",
                dayNum
        };
    }
}
