package com.example.ui.notifications;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivityNotificationsBinding;
import com.example.domain.CardSummaryGenerator;
import com.example.notifications.NotificationInboxStore;
import com.example.ui.alerts.AlertDetailActivity;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.settings.SettingsActivity;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Clean, minimal, date-grouped Header Notification Center.
 * Automatically marks all notifications as seen upon opening (no manual mark-as-read tapping needed)
 * and displays exact arrival date and time for every received notification.
 */
public class NotificationsActivity extends AppCompatActivity {

    private static final String FILTER_ALL = "ALL";
    private static final String FILTER_ALERTS = "ALERTS";
    private static final String FILTER_UPDATES = "UPDATES";

    private ActivityNotificationsBinding binding;
    private PreferencesManager prefs;
    private NotificationAdapter adapter;
    private List<NotificationInboxStore.NotificationEntry> allEntries = new ArrayList<>();
    private String activeFilter = FILTER_ALL;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new PreferencesManager(this);
        prefs.syncOrApplySavedLanguage(this);

        binding = ActivityNotificationsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnNotifSettings.setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        adapter = new NotificationAdapter(prefs, entry -> {
            if (entry.linkedAlert != null) {
                Intent i = new Intent(this, AlertDetailActivity.class);
                i.putExtra("alert", entry.linkedAlert);
                startActivity(i);
            }
        });
        binding.rvNotifications.setLayoutManager(new LinearLayoutManager(this));
        binding.rvNotifications.setAdapter(adapter);

        binding.chipGroupNotifFilter.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                activeFilter = FILTER_ALL;
            } else {
                int id = checkedIds.get(0);
                if (id == R.id.chip_notif_alerts) activeFilter = FILTER_ALERTS;
                else if (id == R.id.chip_notif_updates) activeFilter = FILTER_UPDATES;
                else activeFilter = FILTER_ALL;
            }
            applyFilter();
        });

        binding.btnClearAll.setOnClickListener(v -> {
            if (allEntries.isEmpty()) return;
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.notifications_clear_dialog_title)
                    .setMessage(R.string.notifications_clear_dialog_msg)
                    .setNegativeButton(prefs.isBengali() ? "বাতিল" : "Cancel", (d, w) -> d.dismiss())
                    .setPositiveButton(R.string.notifications_clear_all, (d, w) -> {
                        NotificationInboxStore.clearAll(this);
                        reloadNotifications();
                    })
                    .show();
        });

        // Opening the Header Notification Center automatically marks all notifications as seen
        NotificationInboxStore.markAllRead(this);
        reloadNotifications();
    }

    @Override
    protected void onResume() {
        super.onResume();
        NotificationInboxStore.markAllRead(this);
        reloadNotifications();
    }

    private void reloadNotifications() {
        allEntries = NotificationInboxStore.getAllNotifications(this);
        binding.btnClearAll.setVisibility(allEntries.isEmpty() ? View.GONE : View.VISIBLE);
        applyFilter();
    }

    private void applyFilter() {
        boolean isBn = prefs.isBengali();
        List<NotificationInboxStore.NotificationEntry> filtered = new ArrayList<>();
        for (NotificationInboxStore.NotificationEntry e : allEntries) {
            if (FILTER_ALERTS.equals(activeFilter)) {
                if (NotificationInboxStore.CAT_ALERT.equals(e.category)
                        || NotificationInboxStore.CAT_BULLETIN.equals(e.category)) {
                    filtered.add(e);
                }
            } else if (FILTER_UPDATES.equals(activeFilter)) {
                if (NotificationInboxStore.CAT_WEATHER_UPDATE.equals(e.category)
                        || NotificationInboxStore.CAT_RAIN.equals(e.category)
                        || NotificationInboxStore.CAT_COMMUNITY.equals(e.category)
                        || NotificationInboxStore.CAT_GENERAL.equals(e.category)) {
                    filtered.add(e);
                }
            } else {
                filtered.add(e);
            }
        }

        if (filtered.isEmpty()) {
            binding.tvNotifSubtitle.setText(R.string.notifications_center_subtitle_empty);
            binding.cardNotifEmpty.setVisibility(View.VISIBLE);
            binding.rvNotifications.setVisibility(View.GONE);
            binding.tvNotifEmptyDesc.setText(R.string.notifications_empty_desc);
        } else {
            String countStr = isBn
                    ? CardSummaryGenerator.toBanglaDigits(String.valueOf(filtered.size()))
                    : String.valueOf(filtered.size());
            binding.tvNotifSubtitle.setText(isBn
                    ? countStr + "টি নোটিফিকেশন"
                    : countStr + " notification" + (filtered.size() == 1 ? "" : "s"));
            binding.cardNotifEmpty.setVisibility(View.GONE);
            binding.rvNotifications.setVisibility(View.VISIBLE);
        }

        adapter.submit(buildGroupedRows(filtered, isBn));
    }

    @NonNull
    private List<RowItem> buildGroupedRows(@NonNull List<NotificationInboxStore.NotificationEntry> entries,
                                           boolean isBn) {
        List<RowItem> rows = new ArrayList<>();
        if (entries.isEmpty()) return rows;

        Calendar todayStart = Calendar.getInstance();
        todayStart.set(Calendar.HOUR_OF_DAY, 0);
        todayStart.set(Calendar.MINUTE, 0);
        todayStart.set(Calendar.SECOND, 0);
        todayStart.set(Calendar.MILLISECOND, 0);
        long todayMs = todayStart.getTimeInMillis();
        long yesterdayMs = todayMs - 24L * 60L * 60L * 1000L;

        String lastBucket = null;
        for (NotificationInboxStore.NotificationEntry e : entries) {
            String bucket;
            if (e.receivedAtMillis >= todayMs) {
                bucket = isBn ? "আজ" : "Today";
            } else if (e.receivedAtMillis >= yesterdayMs) {
                bucket = isBn ? "গতকাল" : "Yesterday";
            } else {
                bucket = isBn ? "আগের" : "Earlier";
            }
            if (!bucket.equals(lastBucket)) {
                rows.add(RowItem.header(bucket));
                lastBucket = bucket;
            }
            rows.add(RowItem.entry(e));
        }
        return rows;
    }

    private static final class RowItem {
        static final int TYPE_HEADER = 0;
        static final int TYPE_ENTRY = 1;

        final int type;
        final String headerText;
        final NotificationInboxStore.NotificationEntry entry;

        private RowItem(int type, String headerText, NotificationInboxStore.NotificationEntry entry) {
            this.type = type;
            this.headerText = headerText;
            this.entry = entry;
        }

        static RowItem header(String text) {
            return new RowItem(TYPE_HEADER, text, null);
        }

        static RowItem entry(NotificationInboxStore.NotificationEntry e) {
            return new RowItem(TYPE_ENTRY, null, e);
        }
    }

    private static final class NotificationAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

        interface OnNotificationClick {
            void onClick(@NonNull NotificationInboxStore.NotificationEntry entry);
        }

        private final PreferencesManager prefs;
        private final OnNotificationClick listener;
        private List<RowItem> rows = new ArrayList<>();

        NotificationAdapter(@NonNull PreferencesManager prefs, @NonNull OnNotificationClick listener) {
            this.prefs = prefs;
            this.listener = listener;
        }

        void submit(@NonNull List<RowItem> newRows) {
            this.rows = new ArrayList<>(newRows);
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
            if (viewType == RowItem.TYPE_HEADER) {
                View v = inflater.inflate(R.layout.item_notification_date_header, parent, false);
                return new HeaderVH(v);
            }
            View v = inflater.inflate(R.layout.item_notification_entry, parent, false);
            return new EntryVH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int pos) {
            RowItem row = rows.get(pos);
            if (holder instanceof HeaderVH) {
                ((HeaderVH) holder).tvHeader.setText(row.headerText);
                return;
            }

            EntryVH h = (EntryVH) holder;
            NotificationInboxStore.NotificationEntry item = row.entry;
            Context ctx = h.itemView.getContext();
            boolean isBn = prefs.isBengali();

            int iconRes;
            int bgTint;
            int fgTint;

            if (NotificationInboxStore.CAT_ALERT.equals(item.category)) {
                iconRes = R.drawable.ic_nav_alerts;
                if ("EMERGENCY".equalsIgnoreCase(item.severity)) {
                    bgTint = ContextCompat.getColor(ctx, R.color.severity_emergency_bg);
                    fgTint = ContextCompat.getColor(ctx, R.color.severity_emergency_text);
                } else if ("WARNING".equalsIgnoreCase(item.severity)) {
                    bgTint = ContextCompat.getColor(ctx, R.color.severity_warning_bg);
                    fgTint = ContextCompat.getColor(ctx, R.color.severity_warning_text);
                } else {
                    bgTint = ContextCompat.getColor(ctx, R.color.severity_advisory_bg);
                    fgTint = ContextCompat.getColor(ctx, R.color.severity_advisory_text);
                }
            } else if (NotificationInboxStore.CAT_BULLETIN.equals(item.category)) {
                iconRes = R.drawable.ic_shield_check;
                bgTint = ContextCompat.getColor(ctx, R.color.meteorologist_badge_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.meteorologist_badge_text);
            } else if (NotificationInboxStore.CAT_RAIN.equals(item.category)) {
                iconRes = R.drawable.ic_weather_rain;
                bgTint = ContextCompat.getColor(ctx, R.color.dock_radar_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.dock_radar_fg);
            } else if (NotificationInboxStore.CAT_WEATHER_UPDATE.equals(item.category)) {
                iconRes = R.drawable.ic_weather_partly_cloudy;
                bgTint = ContextCompat.getColor(ctx, R.color.dock_cards_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.dock_cards_fg);
            } else if (NotificationInboxStore.CAT_COMMUNITY.equals(item.category)) {
                iconRes = R.drawable.ic_community;
                bgTint = ContextCompat.getColor(ctx, R.color.dock_community_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.dock_community_fg);
            } else {
                iconRes = R.drawable.ic_notifications;
                bgTint = ContextCompat.getColor(ctx, R.color.md_primary_container);
                fgTint = ContextCompat.getColor(ctx, R.color.md_primary);
            }

            ViewCompat.setBackgroundTintList(h.frameIcon, ColorStateList.valueOf(bgTint));
            h.imgIcon.setImageResource(iconRes);
            h.imgIcon.setImageTintList(ColorStateList.valueOf(fgTint));

            h.tvTitle.setText(item.title);
            // Flatten any legacy multi-line dumps cleanly into a minimal summary
            String cleanBody = item.body.replace("\n", " · ").trim();
            h.tvBody.setText(cleanBody);
            h.tvBody.setVisibility(cleanBody.isEmpty() ? View.GONE : View.VISIBLE);

            h.tvDateTime.setText(NotificationInboxStore.formatExactDateTime(item.receivedAtMillis, prefs));
            h.tvRelativeTime.setText(NotificationInboxStore.formatRelativeHint(item.receivedAtMillis, isBn));

            if (!item.location.isEmpty()) {
                h.tvLocation.setVisibility(View.VISIBLE);
                h.tvLocation.setText(item.location);
            } else {
                h.tvLocation.setVisibility(View.GONE);
            }

            boolean hasDetail = item.linkedAlert != null;
            h.imgChevron.setVisibility(hasDetail ? View.VISIBLE : View.GONE);
            h.cardRoot.setClickable(hasDetail);
            h.cardRoot.setFocusable(hasDetail);
            h.cardRoot.setOnClickListener(hasDetail ? v -> listener.onClick(item) : null);
        }

        @Override
        public int getItemCount() {
            return rows.size();
        }

        static final class HeaderVH extends RecyclerView.ViewHolder {
            final TextView tvHeader;

            HeaderVH(@NonNull View v) {
                super(v);
                tvHeader = v.findViewById(R.id.tv_notif_date_header);
            }
        }

        static final class EntryVH extends RecyclerView.ViewHolder {
            final MaterialCardView cardRoot;
            final FrameLayout frameIcon;
            final ImageView imgIcon, imgChevron;
            final TextView tvRelativeTime, tvTitle, tvBody, tvDateTime, tvLocation;

            EntryVH(@NonNull View v) {
                super(v);
                cardRoot = v.findViewById(R.id.card_notif_root);
                frameIcon = v.findViewById(R.id.frame_notif_icon);
                imgIcon = v.findViewById(R.id.img_notif_icon);
                imgChevron = v.findViewById(R.id.img_notif_chevron);
                tvRelativeTime = v.findViewById(R.id.tv_notif_relative_time);
                tvTitle = v.findViewById(R.id.tv_notif_title);
                tvBody = v.findViewById(R.id.tv_notif_body);
                tvDateTime = v.findViewById(R.id.tv_notif_datetime);
                tvLocation = v.findViewById(R.id.tv_notif_location);
            }
        }
    }
}
