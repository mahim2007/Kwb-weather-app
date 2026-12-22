package com.example.ui.notifications;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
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
import java.util.List;

/**
 * Dedicated Header Notification Center displaying ONLY received notifications
 * along with exact arrival date and time for each entry.
 */
public class NotificationsActivity extends AppCompatActivity {

    private static final String FILTER_ALL = "ALL";
    private static final String FILTER_UNREAD = "UNREAD";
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
            NotificationInboxStore.markRead(this, entry.id);
            reloadNotifications();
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
                if (id == R.id.chip_notif_unread) activeFilter = FILTER_UNREAD;
                else if (id == R.id.chip_notif_alerts) activeFilter = FILTER_ALERTS;
                else if (id == R.id.chip_notif_updates) activeFilter = FILTER_UPDATES;
                else activeFilter = FILTER_ALL;
            }
            applyFilter();
        });

        binding.btnMarkAllRead.setOnClickListener(v -> {
            NotificationInboxStore.markAllRead(this);
            reloadNotifications();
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

        reloadNotifications();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reloadNotifications();
    }

    private void reloadNotifications() {
        allEntries = NotificationInboxStore.getAllNotifications(this);
        boolean isBn = prefs.isBengali();

        int unreadCount = 0;
        for (NotificationInboxStore.NotificationEntry e : allEntries) {
            if (!e.read) unreadCount++;
        }

        if (unreadCount > 0) {
            String num = isBn
                    ? CardSummaryGenerator.toBanglaDigits(String.valueOf(unreadCount))
                    : String.valueOf(unreadCount);
            binding.tvNotifSubtitle.setText(isBn
                    ? num + "টি অপঠিত নোটিফিকেশন"
                    : num + " unread notification" + (unreadCount > 1 ? "s" : ""));
        } else {
            binding.tvNotifSubtitle.setText(R.string.notifications_center_subtitle_empty);
        }

        binding.btnMarkAllRead.setVisibility(unreadCount > 0 ? View.VISIBLE : View.GONE);
        binding.btnClearAll.setVisibility(allEntries.isEmpty() ? View.GONE : View.VISIBLE);
        binding.layoutNotifActions.setVisibility(allEntries.isEmpty() ? View.GONE : View.VISIBLE);

        applyFilter();
    }

    private void applyFilter() {
        boolean isBn = prefs.isBengali();
        List<NotificationInboxStore.NotificationEntry> filtered = new ArrayList<>();
        for (NotificationInboxStore.NotificationEntry e : allEntries) {
            if (FILTER_UNREAD.equals(activeFilter)) {
                if (!e.read) filtered.add(e);
            } else if (FILTER_ALERTS.equals(activeFilter)) {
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

        String countStr = isBn
                ? CardSummaryGenerator.toBanglaDigits(String.valueOf(filtered.size()))
                : String.valueOf(filtered.size());
        binding.tvNotifCountLabel.setText(isBn
                ? "মোট " + countStr + "টি নোটিফিকেশন"
                : countStr + " notification" + (filtered.size() == 1 ? "" : "s"));

        adapter.submit(filtered);

        if (filtered.isEmpty()) {
            binding.cardNotifEmpty.setVisibility(View.VISIBLE);
            binding.rvNotifications.setVisibility(View.GONE);
            binding.tvNotifEmptyDesc.setText(FILTER_UNREAD.equals(activeFilter) && !allEntries.isEmpty()
                    ? R.string.notifications_empty_unread_desc
                    : R.string.notifications_empty_desc);
        } else {
            binding.cardNotifEmpty.setVisibility(View.GONE);
            binding.rvNotifications.setVisibility(View.VISIBLE);
        }
    }

    private static final class NotificationAdapter extends RecyclerView.Adapter<NotificationAdapter.VH> {

        interface OnNotificationClick {
            void onClick(@NonNull NotificationInboxStore.NotificationEntry entry);
        }

        private final PreferencesManager prefs;
        private final OnNotificationClick listener;
        private List<NotificationInboxStore.NotificationEntry> items = new ArrayList<>();

        NotificationAdapter(@NonNull PreferencesManager prefs, @NonNull OnNotificationClick listener) {
            this.prefs = prefs;
            this.listener = listener;
        }

        void submit(@NonNull List<NotificationInboxStore.NotificationEntry> newItems) {
            this.items = new ArrayList<>(newItems);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_notification_entry, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            NotificationInboxStore.NotificationEntry item = items.get(pos);
            Context ctx = h.itemView.getContext();
            boolean isBn = prefs.isBengali();
            float density = ctx.getResources().getDisplayMetrics().density;

            int iconRes;
            int bgTint;
            int fgTint;
            int catLabelRes;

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
                catLabelRes = R.string.notif_cat_alert;
            } else if (NotificationInboxStore.CAT_BULLETIN.equals(item.category)) {
                iconRes = R.drawable.ic_shield_check;
                bgTint = ContextCompat.getColor(ctx, R.color.meteorologist_badge_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.meteorologist_badge_text);
                catLabelRes = R.string.notif_cat_bulletin;
            } else if (NotificationInboxStore.CAT_RAIN.equals(item.category)) {
                iconRes = R.drawable.ic_weather_rain;
                bgTint = ContextCompat.getColor(ctx, R.color.dock_radar_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.dock_radar_fg);
                catLabelRes = R.string.notif_cat_rain;
            } else if (NotificationInboxStore.CAT_WEATHER_UPDATE.equals(item.category)) {
                iconRes = R.drawable.ic_weather_partly_cloudy;
                bgTint = ContextCompat.getColor(ctx, R.color.dock_cards_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.dock_cards_fg);
                catLabelRes = R.string.notif_cat_weather_update;
            } else if (NotificationInboxStore.CAT_COMMUNITY.equals(item.category)) {
                iconRes = R.drawable.ic_community;
                bgTint = ContextCompat.getColor(ctx, R.color.dock_community_bg);
                fgTint = ContextCompat.getColor(ctx, R.color.dock_community_fg);
                catLabelRes = R.string.notif_cat_community;
            } else {
                iconRes = R.drawable.ic_notifications;
                bgTint = ContextCompat.getColor(ctx, R.color.md_primary_container);
                fgTint = ContextCompat.getColor(ctx, R.color.md_primary);
                catLabelRes = R.string.notif_cat_general;
            }

            ViewCompat.setBackgroundTintList(h.frameIcon, ColorStateList.valueOf(bgTint));
            h.imgIcon.setImageResource(iconRes);
            h.imgIcon.setImageTintList(ColorStateList.valueOf(fgTint));

            h.tvCategory.setText(catLabelRes);
            ViewCompat.setBackgroundTintList(h.tvCategory, ColorStateList.valueOf(bgTint));
            h.tvCategory.setTextColor(fgTint);

            h.tvTitle.setText(item.title);
            h.tvBody.setText(item.body);
            h.tvBody.setVisibility(item.body.isEmpty() ? View.GONE : View.VISIBLE);

            // Exact arrival Date & Time + relative age hint
            h.tvDateTime.setText(NotificationInboxStore.formatExactDateTime(item.receivedAtMillis, prefs));
            h.tvRelativeTime.setText(NotificationInboxStore.formatRelativeHint(item.receivedAtMillis, isBn));

            if (!item.location.isEmpty()) {
                h.tvLocation.setVisibility(View.VISIBLE);
                h.tvLocation.setText(item.location);
            } else {
                h.tvLocation.setVisibility(View.GONE);
            }

            if (item.read) {
                h.viewUnreadDot.setVisibility(View.GONE);
                h.cardRoot.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.md_surface));
                h.cardRoot.setStrokeColor(ContextCompat.getColor(ctx, R.color.home_card_stroke));
                h.cardRoot.setStrokeWidth(Math.max(1, (int) (1f * density)));
                h.cardRoot.setCardElevation(1f * density);
                h.tvTitle.setTypeface(null, Typeface.NORMAL);
                h.tvTitle.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_surface_variant));
                h.tvBody.setAlpha(0.85f);
            } else {
                h.viewUnreadDot.setVisibility(View.VISIBLE);
                h.cardRoot.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.alert_unread_card_bg));
                h.cardRoot.setStrokeColor(ContextCompat.getColor(ctx, R.color.alert_unread_card_stroke));
                h.cardRoot.setStrokeWidth(Math.max(2, (int) (1.5f * density)));
                h.cardRoot.setCardElevation(3f * density);
                h.tvTitle.setTypeface(null, Typeface.BOLD);
                h.tvTitle.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_surface));
                h.tvBody.setAlpha(1.0f);
            }

            h.cardRoot.setOnClickListener(v -> listener.onClick(item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final MaterialCardView cardRoot;
            final FrameLayout frameIcon;
            final ImageView imgIcon;
            final TextView tvCategory, tvRelativeTime, tvTitle, tvBody, tvDateTime, tvLocation;
            final View viewUnreadDot;

            VH(@NonNull View v) {
                super(v);
                cardRoot = v.findViewById(R.id.card_notif_root);
                frameIcon = v.findViewById(R.id.frame_notif_icon);
                imgIcon = v.findViewById(R.id.img_notif_icon);
                tvCategory = v.findViewById(R.id.tv_notif_category);
                tvRelativeTime = v.findViewById(R.id.tv_notif_relative_time);
                viewUnreadDot = v.findViewById(R.id.view_notif_unread_dot);
                tvTitle = v.findViewById(R.id.tv_notif_title);
                tvBody = v.findViewById(R.id.tv_notif_body);
                tvDateTime = v.findViewById(R.id.tv_notif_datetime);
                tvLocation = v.findViewById(R.id.tv_notif_location);
            }
        }
    }
}
