package com.example.ui.common;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.model.CloudModels;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.domain.WeatherFormatter;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.List;

/**
 * Reusable RecyclerView adapters for hourly forecasts, daily forecasts,
 * weather alerts, and structured Material 3 list cards.
 */
public final class WeatherAdapters {

    private WeatherAdapters() {}

    public static class HourlyAdapter extends RecyclerView.Adapter<HourlyAdapter.VH> {
        private List<WeatherSnapshot.HourlyPoint> items = new ArrayList<>();
        private final PreferencesManager prefs;

        public HourlyAdapter(PreferencesManager prefs) {
            this.prefs = prefs;
        }

        public void submit(List<WeatherSnapshot.HourlyPoint> list) {
            this.items = list != null ? list : new ArrayList<>();
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_hourly_weather, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            WeatherSnapshot.HourlyPoint p = items.get(pos);
            boolean isNow = (pos == 0);
            h.tvTime.setText(isNow
                    ? h.itemView.getContext().getString(R.string.home_now_label)
                    : WeatherFormatter.formatIsoHour(p.isoTime));
            h.imgIcon.setImageResource(WeatherFormatter.weatherIconRes(p.weatherCode));
            h.tvTemp.setText(WeatherFormatter.formatTempNumber(p.temperatureC, prefs));
            h.tvRain.setText(p.rainProbability + "%");

            int bg = ContextCompat.getColor(h.itemView.getContext(),
                    isNow ? R.color.md_primary_container : R.color.md_surface);
            int stroke = ContextCompat.getColor(h.itemView.getContext(),
                    isNow ? R.color.md_primary : R.color.md_outline_variant);
            h.cardRoot.setCardBackgroundColor(bg);
            h.cardRoot.setStrokeColor(stroke);
            h.tvTime.setTextColor(ContextCompat.getColor(h.itemView.getContext(),
                    isNow ? R.color.md_primary : R.color.md_on_surface_variant));
        }

        @Override public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            final MaterialCardView cardRoot;
            final TextView tvTime, tvTemp, tvRain;
            final ImageView imgIcon;
            VH(View v) {
                super(v);
                cardRoot = v.findViewById(R.id.card_hour_root);
                tvTime = v.findViewById(R.id.tv_hour_time);
                imgIcon = v.findViewById(R.id.img_hour_icon);
                tvTemp = v.findViewById(R.id.tv_hour_temp);
                tvRain = v.findViewById(R.id.tv_hour_rain);
            }
        }
    }

    public static class DailyAdapter extends RecyclerView.Adapter<DailyAdapter.VH> {
        private List<WeatherSnapshot.DailyPoint> items = new ArrayList<>();
        private final PreferencesManager prefs;

        public DailyAdapter(PreferencesManager prefs) {
            this.prefs = prefs;
        }

        public void submit(List<WeatherSnapshot.DailyPoint> list) {
            this.items = list != null ? list : new ArrayList<>();
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_daily_weather, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            WeatherSnapshot.DailyPoint d = items.get(pos);
            boolean isBn = prefs.isBengali();
            h.tvDay.setText(formatFriendlyDay(h.itemView.getContext(), d.isoDate, pos, isBn));
            h.tvCond.setText(WeatherFormatter.weatherDescription(d.weatherCode, isBn)
                    + " • " + WeatherFormatter.formatWind(d.windSpeedMaxKmh, prefs));
            h.imgIcon.setImageResource(WeatherFormatter.weatherIconRes(d.weatherCode));
            h.tvRain.setText(d.rainProbabilityMax + "%");
            h.tvTemps.setText(WeatherFormatter.formatTempNumber(d.maxTempC, prefs) + " / "
                    + WeatherFormatter.formatTempNumber(d.minTempC, prefs));
            h.tvUncertainty.setVisibility(d.extendedUncertain ? View.VISIBLE : View.GONE);
            h.divider.setVisibility(pos == items.size() - 1 ? View.GONE : View.VISIBLE);
        }

        private String formatFriendlyDay(android.content.Context ctx, String isoDate, int pos, boolean isBn) {
            if (pos == 0) return ctx.getString(R.string.home_today_label);
            if (pos == 1) return ctx.getString(R.string.home_tomorrow_label);
            if (isoDate == null || isoDate.length() < 10) return isoDate != null ? isoDate : "";
            try {
                java.text.SimpleDateFormat parser = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US);
                java.util.Date date = parser.parse(isoDate);
                if (date != null) {
                    java.util.Calendar cal = java.util.Calendar.getInstance();
                    cal.setTime(date);
                    int dow = cal.get(java.util.Calendar.DAY_OF_WEEK);
                    int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
                    if (isBn) {
                        String[] bnDays = {"", "রবিবার", "সোমবার", "মঙ্গলবার", "বুধবার", "বৃহস্পতিবার", "শুক্রবার", "শনিবার"};
                        return bnDays[dow] + ", " + com.example.domain.CardSummaryGenerator.toBanglaDigits(String.valueOf(day));
                    } else {
                        return new java.text.SimpleDateFormat("EEE, dd MMM", java.util.Locale.US).format(date);
                    }
                }
            } catch (Exception ignored) {
            }
            return isoDate;
        }

        @Override public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            final TextView tvDay, tvCond, tvRain, tvTemps, tvUncertainty;
            final ImageView imgIcon;
            final View divider;
            VH(View v) {
                super(v);
                tvDay = v.findViewById(R.id.tv_day_name);
                tvCond = v.findViewById(R.id.tv_day_cond);
                tvUncertainty = v.findViewById(R.id.tv_day_uncertainty);
                imgIcon = v.findViewById(R.id.img_day_icon);
                tvRain = v.findViewById(R.id.tv_day_rain);
                tvTemps = v.findViewById(R.id.tv_day_temps);
                divider = v.findViewById(R.id.divider_daily);
            }
        }
    }

    public static class AlertRow {
        public static final int TYPE_HEADER = 0;
        public static final int TYPE_ALERT = 1;

        public final int type;
        public final String sectionTitle;
        public final boolean isOfficialSection;
        public final CloudModels.WeatherAlertItem alert;

        private AlertRow(int type, String sectionTitle, boolean isOfficialSection,
                         CloudModels.WeatherAlertItem alert) {
            this.type = type;
            this.sectionTitle = sectionTitle;
            this.isOfficialSection = isOfficialSection;
            this.alert = alert;
        }

        public static AlertRow header(String title, boolean isOfficialSection) {
            return new AlertRow(TYPE_HEADER, title, isOfficialSection, null);
        }

        public static AlertRow item(CloudModels.WeatherAlertItem alert) {
            return new AlertRow(TYPE_ALERT, null, alert != null && !alert.automated, alert);
        }
    }

    public static class AlertAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        public interface OnAlertClick { void onClick(CloudModels.WeatherAlertItem item); }
        private List<AlertRow> rows = new ArrayList<>();
        private final OnAlertClick listener;

        public AlertAdapter(OnAlertClick listener) {
            this.listener = listener;
        }

        public void submit(List<CloudModels.WeatherAlertItem> list) {
            List<AlertRow> wrapped = new ArrayList<>();
            if (list != null) {
                for (CloudModels.WeatherAlertItem item : list) {
                    wrapped.add(AlertRow.item(item));
                }
            }
            submitRows(wrapped);
        }

        public void submitRows(List<AlertRow> newRows) {
            this.rows = newRows != null ? newRows : new ArrayList<>();
            notifyDataSetChanged();
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == AlertRow.TYPE_HEADER) {
                View v = inflater.inflate(R.layout.item_alert_section_header, parent, false);
                return new HeaderVH(v);
            }
            View v = inflater.inflate(R.layout.item_alert_card, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int pos) {
            AlertRow row = rows.get(pos);
            android.content.Context ctx = holder.itemView.getContext();

            if (holder instanceof HeaderVH) {
                HeaderVH hh = (HeaderVH) holder;
                hh.tvTitle.setText(row.sectionTitle);
                int dotColor = ContextCompat.getColor(ctx,
                        row.isOfficialSection ? R.color.md_primary : R.color.severity_warning_text);
                androidx.core.view.ViewCompat.setBackgroundTintList(
                        hh.viewDot, android.content.res.ColorStateList.valueOf(dotColor));
                return;
            }

            VH h = (VH) holder;
            CloudModels.WeatherAlertItem a = row.alert;
            if (a == null) return;

            int sevBgColor;
            int sevTextColor;
            int labelRes;
            if ("EMERGENCY".equalsIgnoreCase(a.severity)) {
                sevBgColor = ContextCompat.getColor(ctx, R.color.severity_emergency_bg);
                sevTextColor = ContextCompat.getColor(ctx, R.color.severity_emergency_text);
                labelRes = R.string.severity_emergency;
            } else if ("WARNING".equalsIgnoreCase(a.severity)) {
                sevBgColor = ContextCompat.getColor(ctx, R.color.severity_warning_bg);
                sevTextColor = ContextCompat.getColor(ctx, R.color.severity_warning_text);
                labelRes = R.string.severity_warning;
            } else if ("ADVISORY".equalsIgnoreCase(a.severity)) {
                sevBgColor = ContextCompat.getColor(ctx, R.color.severity_advisory_bg);
                sevTextColor = ContextCompat.getColor(ctx, R.color.severity_advisory_text);
                labelRes = R.string.severity_advisory;
            } else {
                sevBgColor = ContextCompat.getColor(ctx, R.color.severity_info_bg);
                sevTextColor = ContextCompat.getColor(ctx, R.color.severity_info_text);
                labelRes = R.string.severity_info;
            }

            h.viewAccent.setBackgroundColor(sevTextColor);
            androidx.core.view.ViewCompat.setBackgroundTintList(
                    h.frameIcon, android.content.res.ColorStateList.valueOf(sevBgColor));
            h.imgTypeIcon.setImageResource(resolveHazardIcon(a));
            h.imgTypeIcon.setImageTintList(android.content.res.ColorStateList.valueOf(sevTextColor));

            h.tvSeverity.setText(labelRes);
            androidx.core.view.ViewCompat.setBackgroundTintList(
                    h.tvSeverity, android.content.res.ColorStateList.valueOf(sevBgColor));
            h.tvSeverity.setTextColor(sevTextColor);

            h.tvSource.setText(a.source != null && !a.source.trim().isEmpty()
                    ? a.source : "Kaktarua WeatherBird");
            h.tvTitle.setText(a.title != null ? a.title : "");
            h.tvDesc.setText(a.description != null ? a.description : "");

            String firstAction = extractFirstActionLine(a.recommendedActions);
            if (!firstAction.isEmpty()) {
                h.layoutQuickAction.setVisibility(View.VISIBLE);
                h.tvQuickAction.setText(firstAction);
            } else {
                h.layoutQuickAction.setVisibility(View.GONE);
            }

            String loc = a.location != null && !a.location.trim().isEmpty() ? a.location.trim() : "Bangladesh";
            String valid = (a.expiresAtText != null && !a.expiresAtText.trim().isEmpty())
                    ? a.expiresAtText.trim()
                    : (a.status != null ? a.status : "ACTIVE");
            h.tvMeta.setText(loc + " • " + valid);
            h.cardRoot.setOnClickListener(v -> listener.onClick(a));
        }

        private static int resolveHazardIcon(@NonNull CloudModels.WeatherAlertItem a) {
            if (!a.automated) return R.drawable.ic_shield_check;
            String t = a.alertType != null ? a.alertType.toUpperCase(java.util.Locale.US) : "";
            if (t.contains("STORM") || t.contains("LIGHTNING")) return R.drawable.ic_weather_storm;
            if (t.contains("RAIN") || t.contains("FLOOD")) return R.drawable.ic_weather_rain;
            if (t.contains("WIND") || t.contains("CYCLONE")) return R.drawable.ic_metric_wind_swirl;
            if (t.contains("HEAT") || t.contains("UV")) return R.drawable.ic_weather_sun;
            if (t.contains("FOG") || t.contains("MIST")) return R.drawable.ic_weather_fog;
            if (t.contains("COLD")) return R.drawable.ic_weather_cloud;
            return R.drawable.ic_nav_alerts;
        }

        private static String extractFirstActionLine(String actions) {
            if (actions == null || actions.trim().isEmpty()) return "";
            String[] lines = actions.split("\\r?\\n");
            for (String line : lines) {
                String clean = line.replace("•", "").replace("-", "").trim();
                if (!clean.isEmpty()) return clean;
            }
            return "";
        }

        @Override public int getItemCount() { return rows.size(); }

        static class HeaderVH extends RecyclerView.ViewHolder {
            final View viewDot;
            final TextView tvTitle;
            HeaderVH(View v) {
                super(v);
                viewDot = v.findViewById(R.id.view_section_dot);
                tvTitle = v.findViewById(R.id.tv_section_title);
            }
        }

        static class VH extends RecyclerView.ViewHolder {
            final MaterialCardView cardRoot;
            final View viewAccent, layoutQuickAction;
            final android.widget.FrameLayout frameIcon;
            final ImageView imgTypeIcon;
            final TextView tvSeverity, tvSource, tvTitle, tvDesc, tvQuickAction, tvMeta;
            VH(View v) {
                super(v);
                cardRoot = v.findViewById(R.id.card_alert_root);
                viewAccent = v.findViewById(R.id.view_alert_accent);
                frameIcon = v.findViewById(R.id.frame_alert_icon);
                imgTypeIcon = v.findViewById(R.id.img_alert_type_icon);
                tvSeverity = v.findViewById(R.id.tv_alert_severity);
                tvSource = v.findViewById(R.id.tv_alert_source);
                tvTitle = v.findViewById(R.id.tv_alert_title);
                tvDesc = v.findViewById(R.id.tv_alert_desc);
                layoutQuickAction = v.findViewById(R.id.layout_alert_quick_action);
                tvQuickAction = v.findViewById(R.id.tv_alert_quick_action);
                tvMeta = v.findViewById(R.id.tv_alert_meta);
            }
        }
    }

    public static class SimpleCardItem {
        public final String title;
        public final String subtitle;
        public final String badge;
        public final String footer;
        public final String primaryBtnLabel;
        public final String secondaryBtnLabel;
        public final String dangerBtnLabel;
        public final Runnable onCardClick;
        public final Runnable onPrimaryClick;
        public final Runnable onSecondaryClick;
        public final Runnable onDangerClick;

        public SimpleCardItem(String title, String subtitle, String badge, String footer,
                              String primaryBtnLabel, String secondaryBtnLabel,
                              Runnable onCardClick, Runnable onPrimaryClick, Runnable onSecondaryClick) {
            this(title, subtitle, badge, footer, primaryBtnLabel, secondaryBtnLabel, null,
                    onCardClick, onPrimaryClick, onSecondaryClick, null);
        }

        public SimpleCardItem(String title, String subtitle, String badge, String footer,
                              String primaryBtnLabel, String secondaryBtnLabel, String dangerBtnLabel,
                              Runnable onCardClick, Runnable onPrimaryClick, Runnable onSecondaryClick,
                              Runnable onDangerClick) {
            this.title = title;
            this.subtitle = subtitle;
            this.badge = badge;
            this.footer = footer;
            this.primaryBtnLabel = primaryBtnLabel;
            this.secondaryBtnLabel = secondaryBtnLabel;
            this.dangerBtnLabel = dangerBtnLabel;
            this.onCardClick = onCardClick;
            this.onPrimaryClick = onPrimaryClick;
            this.onSecondaryClick = onSecondaryClick;
            this.onDangerClick = onDangerClick;
        }
    }

    public static class SimpleCardAdapter extends RecyclerView.Adapter<SimpleCardAdapter.VH> {
        private List<SimpleCardItem> items = new ArrayList<>();

        public void submit(List<SimpleCardItem> list) {
            this.items = list != null ? list : new ArrayList<>();
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_simple_list_card, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            SimpleCardItem item = items.get(pos);
            h.tvTitle.setText(item.title);
            h.tvSubtitle.setText(item.subtitle);

            if (item.badge != null && !item.badge.isEmpty()) {
                h.tvBadge.setVisibility(View.VISIBLE);
                h.tvBadge.setText(item.badge);
            } else {
                h.tvBadge.setVisibility(View.GONE);
            }

            if (item.footer != null && !item.footer.isEmpty()) {
                h.tvFooter.setVisibility(View.VISIBLE);
                h.tvFooter.setText(item.footer);
            } else {
                h.tvFooter.setVisibility(View.GONE);
            }

            boolean hasPrimary = item.primaryBtnLabel != null && !item.primaryBtnLabel.isEmpty();
            boolean hasSecondary = item.secondaryBtnLabel != null && !item.secondaryBtnLabel.isEmpty();
            boolean hasDanger = item.dangerBtnLabel != null && !item.dangerBtnLabel.isEmpty();
            h.layoutActions.setVisibility((hasPrimary || hasSecondary || hasDanger) ? View.VISIBLE : View.GONE);

            if (hasPrimary) {
                h.btnPrimary.setVisibility(View.VISIBLE);
                h.btnPrimary.setText(item.primaryBtnLabel);
                h.btnPrimary.setOnClickListener(v -> { if (item.onPrimaryClick != null) item.onPrimaryClick.run(); });
            } else {
                h.btnPrimary.setVisibility(View.GONE);
            }

            if (hasSecondary) {
                h.btnSecondary.setVisibility(View.VISIBLE);
                h.btnSecondary.setText(item.secondaryBtnLabel);
                h.btnSecondary.setOnClickListener(v -> { if (item.onSecondaryClick != null) item.onSecondaryClick.run(); });
            } else {
                h.btnSecondary.setVisibility(View.GONE);
            }

            if (h.btnDanger != null) {
                if (hasDanger) {
                    h.btnDanger.setVisibility(View.VISIBLE);
                    h.btnDanger.setText(item.dangerBtnLabel);
                    h.btnDanger.setOnClickListener(v -> { if (item.onDangerClick != null) item.onDangerClick.run(); });
                } else {
                    h.btnDanger.setVisibility(View.GONE);
                }
            }

            h.cardRoot.setOnClickListener(v -> { if (item.onCardClick != null) item.onCardClick.run(); });
        }

        @Override public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            final MaterialCardView cardRoot;
            final TextView tvTitle, tvSubtitle, tvBadge, tvFooter;
            final View layoutActions;
            final MaterialButton btnPrimary, btnSecondary, btnDanger;
            VH(View v) {
                super(v);
                cardRoot = v.findViewById(R.id.card_item_root);
                tvTitle = v.findViewById(R.id.tv_item_title);
                tvSubtitle = v.findViewById(R.id.tv_item_subtitle);
                tvBadge = v.findViewById(R.id.tv_item_badge);
                tvFooter = v.findViewById(R.id.tv_item_footer);
                layoutActions = v.findViewById(R.id.layout_item_actions);
                btnPrimary = v.findViewById(R.id.btn_item_primary);
                btnSecondary = v.findViewById(R.id.btn_item_secondary);
                btnDanger = v.findViewById(R.id.btn_item_danger);
            }
        }
    }
}
