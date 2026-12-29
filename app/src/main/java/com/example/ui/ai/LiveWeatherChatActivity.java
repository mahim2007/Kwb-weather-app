package com.example.ui.ai;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.firebase.GoogleAuthHelper;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityLiveWeatherChatBinding;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.ListenerRegistration;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Real-time Community Weather Live Chat inside Kaktarua AI.
 * - Both regular users and Admins/Meteorologists can share live weather updates.
 * - Admin / Super Admin / Meteorologist messages are prominently highlighted with verified tags.
 * - Backed by Firestore (/live_chat_messages) with server-side anti-spoofing rules.
 */
public class LiveWeatherChatActivity extends AppCompatActivity {

    private static final int CHAT_HISTORY_LIMIT = 80;

    private static final int[] AVATAR_BG_COLORS = {
            Color.parseColor("#DBEAFE"),
            Color.parseColor("#DCFCE7"),
            Color.parseColor("#FCE7F3"),
            Color.parseColor("#EDE9FE"),
            Color.parseColor("#FEF3C7"),
            Color.parseColor("#CCFBF1"),
            Color.parseColor("#FFEDD5")
    };

    private static final int[] AVATAR_TEXT_COLORS = {
            Color.parseColor("#1E3A8A"),
            Color.parseColor("#166534"),
            Color.parseColor("#9D174D"),
            Color.parseColor("#5B21B6"),
            Color.parseColor("#92400E"),
            Color.parseColor("#115E59"),
            Color.parseColor("#9A3412")
    };

    private ActivityLiveWeatherChatBinding binding;
    private PreferencesManager prefs;
    private FirestoreRepository firestore;
    private LiveChatAdapter adapter;
    private ListenerRegistration chatRegistration;

    private final List<CloudModels.LiveChatMessage> messages = new ArrayList<>();
    private String currentUserRole = "USER";
    private String currentUserId = "";
    private boolean isBn = true;
    private boolean sending = false;
    private boolean initialLoadDone = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        binding = ActivityLiveWeatherChatBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        prefs = new PreferencesManager(this);
        isBn = prefs.isBengali();
        firestore = WeatherRepository.getInstance(this).getFirestore();

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnChatInfo.setOnClickListener(v -> showGuidelinesDialog());
        binding.btnSigninChat.setOnClickListener(v -> signInForChat());

        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true);
        binding.rvLiveChat.setLayoutManager(lm);
        adapter = new LiveChatAdapter(messages, isBn, this::onMessageLongPressed);
        binding.rvLiveChat.setAdapter(adapter);

        setupComposer();
        refreshAuthStateAndAttachListener();
    }

    @Override
    protected void onDestroy() {
        detachChatListener();
        super.onDestroy();
    }

    private void setupComposer() {
        binding.btnSendLive.setOnClickListener(v -> sendMessage());
        binding.etLiveMessage.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage();
                return true;
            }
            return false;
        });
        binding.etLiveMessage.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateSendButtonAppearance();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        updateSendButtonAppearance();
    }

    private void updateSendButtonAppearance() {
        if (binding == null) return;
        String txt = binding.etLiveMessage.getText() != null
                ? binding.etLiveMessage.getText().toString().trim() : "";
        boolean canSend = firestore.isSignedIn() && !sending && !txt.isEmpty();
        binding.btnSendLive.setEnabled(!sending);
        binding.btnSendLive.setAlpha(canSend ? 1f : 0.45f);
    }

    private void refreshAuthStateAndAttachListener() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        boolean signedIn = user != null && user.getUid() != null && !user.getUid().trim().isEmpty();
        currentUserId = signedIn ? user.getUid() : "";
        adapter.setCurrentUserId(currentUserId);

        binding.layoutSigninBanner.setVisibility(signedIn ? View.GONE : View.VISIBLE);
        binding.etLiveMessage.setEnabled(signedIn);
        updateSendButtonAppearance();

        if (!signedIn) {
            binding.progressLoading.setVisibility(View.GONE);
            binding.layoutEmptyState.setVisibility(View.VISIBLE);
            updateHeaderParticipants();
            return;
        }

        // Fetch verified user role so Admin / Super Admin / Meteorologist posts carry official tags
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                currentUserRole = role != null ? role : "USER";
                adapter.setCanModerate("SUPER_ADMIN".equals(currentUserRole) || "ADMIN".equals(currentUserRole));
            }

            @Override
            public void onError(String message) {
                currentUserRole = "USER";
            }
        });

        attachChatListener();
    }

    private void attachChatListener() {
        detachChatListener();
        binding.progressLoading.setVisibility(messages.isEmpty() ? View.VISIBLE : View.GONE);
        chatRegistration = firestore.observeLiveChatMessages(CHAT_HISTORY_LIMIT,
                new FirestoreRepository.Callback<List<CloudModels.LiveChatMessage>>() {
                    @Override
                    public void onSuccess(List<CloudModels.LiveChatMessage> list) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.progressLoading.setVisibility(View.GONE);

                        boolean shouldAutoScroll = !initialLoadDone || isNearBottom();
                        int prevCount = messages.size();
                        messages.clear();
                        if (list != null) {
                            messages.addAll(list);
                        }
                        adapter.notifyDataSetChanged();
                        binding.layoutEmptyState.setVisibility(messages.isEmpty() ? View.VISIBLE : View.GONE);
                        updateHeaderParticipants();

                        if (!messages.isEmpty() && (shouldAutoScroll || messages.size() > prevCount)) {
                            binding.rvLiveChat.scrollToPosition(messages.size() - 1);
                        }
                        initialLoadDone = true;
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.progressLoading.setVisibility(View.GONE);
                        binding.layoutEmptyState.setVisibility(messages.isEmpty() ? View.VISIBLE : View.GONE);
                        Toast.makeText(LiveWeatherChatActivity.this, message, Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void detachChatListener() {
        if (chatRegistration != null) {
            chatRegistration.remove();
            chatRegistration = null;
        }
    }

    private boolean isNearBottom() {
        RecyclerView.LayoutManager lm = binding.rvLiveChat.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager) || messages.isEmpty()) return true;
        int lastVisible = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        return lastVisible >= messages.size() - 3;
    }

    private void updateHeaderParticipants() {
        Set<String> uniqueUsers = new LinkedHashSet<>();
        List<String> initialsList = new ArrayList<>();
        for (int i = messages.size() - 1; i >= 0; i--) {
            CloudModels.LiveChatMessage m = messages.get(i);
            if (m == null) continue;
            String key = (m.userId != null && !m.userId.isEmpty()) ? m.userId : m.senderName;
            if (key != null && uniqueUsers.add(key)) {
                initialsList.add(extractInitials(m.senderName));
            }
        }
        int count = Math.max(uniqueUsers.size(), firestore.isSignedIn() ? 1 : 0);
        String formatted = getString(R.string.live_chat_members_fmt, count);
        binding.tvParticipantCount.setText(isBn ? toBanglaDigits(formatted) : formatted);

        TextView[] slots = {binding.tvStackAvatar1, binding.tvStackAvatar2, binding.tvStackAvatar3};
        if (initialsList.isEmpty()) {
            slots[0].setText("KW");
            slots[1].setText("BD");
            slots[2].setText("AI");
            for (TextView s : slots) s.setVisibility(View.VISIBLE);
        } else {
            for (int i = 0; i < slots.length; i++) {
                if (i < initialsList.size()) {
                    slots[i].setText(initialsList.get(i));
                    slots[i].setVisibility(View.VISIBLE);
                } else {
                    slots[i].setVisibility(View.GONE);
                }
            }
        }
    }

    private void sendMessage() {
        if (sending) return;
        if (!firestore.isSignedIn()) {
            Toast.makeText(this, R.string.live_chat_signin_required, Toast.LENGTH_SHORT).show();
            signInForChat();
            return;
        }
        String text = binding.etLiveMessage.getText() != null
                ? binding.etLiveMessage.getText().toString().trim() : "";
        if (text.isEmpty()) return;

        sending = true;
        updateSendButtonAppearance();
        String activeLoc = prefs.getActiveLocationName();

        firestore.sendLiveChatMessage(text, currentUserRole, activeLoc, new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String docId) {
                if (isFinishing() || isDestroyed()) return;
                sending = false;
                binding.etLiveMessage.setText("");
                updateSendButtonAppearance();
                if (!messages.isEmpty()) {
                    binding.rvLiveChat.scrollToPosition(messages.size() - 1);
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                sending = false;
                updateSendButtonAppearance();
                Toast.makeText(LiveWeatherChatActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void onMessageLongPressed(@NonNull CloudModels.LiveChatMessage msg) {
        if (msg.id == null || msg.id.isEmpty()) return;
        boolean isMine = !currentUserId.isEmpty() && currentUserId.equals(msg.userId);
        boolean isAdmin = "SUPER_ADMIN".equals(currentUserRole) || "ADMIN".equals(currentUserRole);
        if (!isMine && !isAdmin) return;

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.live_chat_delete_title)
                .setMessage(R.string.live_chat_delete_msg)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.live_chat_delete_btn, (d, which) ->
                        firestore.deleteLiveChatMessage(msg.id, new FirestoreRepository.Callback<Void>() {
                            @Override
                            public void onSuccess(Void data) {
                                if (!isFinishing() && !isDestroyed()) {
                                    Toast.makeText(LiveWeatherChatActivity.this,
                                            R.string.live_chat_deleted_toast, Toast.LENGTH_SHORT).show();
                                }
                            }

                            @Override
                            public void onError(String message) {
                                if (!isFinishing() && !isDestroyed()) {
                                    Toast.makeText(LiveWeatherChatActivity.this, message, Toast.LENGTH_SHORT).show();
                                }
                            }
                        }))
                .show();
    }

    private void showGuidelinesDialog() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.live_chat_info_title)
                .setMessage(R.string.live_chat_info_body)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void signInForChat() {
        binding.btnSigninChat.setEnabled(false);
        GoogleAuthHelper.signInInteractive(this, new GoogleAuthHelper.AuthCallback() {
            @Override
            public void onSuccess(FirebaseUser user) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnSigninChat.setEnabled(true);
                refreshAuthStateAndAttachListener();
            }

            @Override
            public void onCancelled() {
                if (isFinishing() || isDestroyed()) return;
                binding.btnSigninChat.setEnabled(true);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnSigninChat.setEnabled(true);
                Toast.makeText(LiveWeatherChatActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private static String extractInitials(String name) {
        if (name == null || name.trim().isEmpty()) return "U";
        String trimmed = name.trim();
        String[] parts = trimmed.split("\\s+");
        if (parts.length >= 2) {
            int cp1 = parts[0].codePointAt(0);
            int cp2 = parts[1].codePointAt(0);
            return (new String(Character.toChars(cp1)) + new String(Character.toChars(cp2)))
                    .toUpperCase(Locale.ROOT);
        }
        int cp1 = trimmed.codePointAt(0);
        String first = new String(Character.toChars(cp1));
        int nextIdx = Character.charCount(cp1);
        if (nextIdx < trimmed.length()) {
            int cp2 = trimmed.codePointAt(nextIdx);
            return (first + new String(Character.toChars(cp2))).toUpperCase(Locale.ROOT);
        }
        return first.toUpperCase(Locale.ROOT);
    }

    private static String toBanglaDigits(@NonNull String s) {
        char[] bn = {'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') sb.append(bn[c - '0']);
            else sb.append(c);
        }
        return sb.toString();
    }

    // =========================================================================
    // LIVE CHAT ADAPTER
    // =========================================================================

    private interface LongPressListener {
        void onLongPress(@NonNull CloudModels.LiveChatMessage msg);
    }

    private static class LiveChatAdapter extends RecyclerView.Adapter<LiveChatAdapter.VH> {
        private final List<CloudModels.LiveChatMessage> items;
        private final boolean isBn;
        private final LongPressListener longPressListener;
        private final SimpleDateFormat timeFmt = new SimpleDateFormat("h:mm a", Locale.US);
        private String currentUserId = "";
        private boolean canModerate = false;

        LiveChatAdapter(List<CloudModels.LiveChatMessage> items,
                        boolean isBn,
                        LongPressListener longPressListener) {
            this.items = items;
            this.isBn = isBn;
            this.longPressListener = longPressListener;
        }

        void setCurrentUserId(String uid) {
            this.currentUserId = uid != null ? uid : "";
            notifyDataSetChanged();
        }

        void setCanModerate(boolean canModerate) {
            this.canModerate = canModerate;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_live_chat_message, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            CloudModels.LiveChatMessage m = items.get(position);
            boolean isMine = !currentUserId.isEmpty() && currentUserId.equals(m.userId);
            String role = m.senderRole != null ? m.senderRole : "USER";
            boolean isSuperAdmin = "SUPER_ADMIN".equals(role);
            boolean isAdmin = "ADMIN".equals(role);
            boolean isMeteorologist = "METEOROLOGIST".equals(role);
            boolean isOfficial = isSuperAdmin || isAdmin || isMeteorologist;

            String timeText = "";
            if (m.createdAt != null) {
                String rawTime = timeFmt.format(new Date(m.createdAt.toDate().getTime()));
                timeText = isBn ? toBanglaDigits(rawTime) : rawTime;
            }

            if (isMine) {
                h.layoutOther.setVisibility(View.GONE);
                h.layoutMine.setVisibility(View.VISIBLE);
                h.tvMineTime.setText(timeText);
                h.tvMineText.setText(m.text != null ? m.text : "");

                if (isOfficial) {
                    applyOfficialRoleBadge(h.tvMineRoleBadge, role);
                    h.tvMineRoleBadge.setVisibility(View.VISIBLE);
                } else {
                    h.tvMineRoleBadge.setVisibility(View.GONE);
                }

                // Own messages keep the signature emerald bubble; Admins/Super Admins get a crisp gold outline feel via badge
                h.boxMineBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_mine);
                h.tvMineText.setTextColor(Color.WHITE);
            } else {
                h.layoutMine.setVisibility(View.GONE);
                h.layoutOther.setVisibility(View.VISIBLE);

                String displayName = (m.senderName != null && !m.senderName.trim().isEmpty())
                        ? m.senderName.trim() : "Member";
                h.tvOtherName.setText(displayName);
                h.tvOtherTime.setText(timeText);
                h.tvOtherText.setText(m.text != null ? m.text : "");

                if (m.locationName != null && !m.locationName.trim().isEmpty()) {
                    h.tvOtherLocation.setText(m.locationName.trim());
                    h.tvOtherLocation.setVisibility(View.VISIBLE);
                } else {
                    h.tvOtherLocation.setVisibility(View.GONE);
                }

                // Pastel circular initials avatar (gold for Admin/Super Admin, blue for Meteorologist)
                h.tvOtherAvatar.setText(extractInitials(displayName));
                if (isSuperAdmin || isAdmin) {
                    h.tvOtherAvatar.setBackgroundTintList(ColorStateList.valueOf(
                            ContextCompat.getColor(h.itemView.getContext(), R.color.severity_advisory_bg)));
                    h.tvOtherAvatar.setTextColor(
                            ContextCompat.getColor(h.itemView.getContext(), R.color.severity_advisory_text));
                } else if (isMeteorologist) {
                    h.tvOtherAvatar.setBackgroundTintList(ColorStateList.valueOf(
                            ContextCompat.getColor(h.itemView.getContext(), R.color.meteorologist_badge_bg)));
                    h.tvOtherAvatar.setTextColor(
                            ContextCompat.getColor(h.itemView.getContext(), R.color.meteorologist_badge_text));
                } else {
                    int idx = Math.abs((m.userId != null ? m.userId : displayName).hashCode()) % AVATAR_BG_COLORS.length;
                    h.tvOtherAvatar.setBackgroundTintList(ColorStateList.valueOf(AVATAR_BG_COLORS[idx]));
                    h.tvOtherAvatar.setTextColor(AVATAR_TEXT_COLORS[idx]);
                }

                // Official Admin / Super Admin / Meteorologist highlighted bubble + prominent role badge
                if (isSuperAdmin || isAdmin) {
                    applyOfficialRoleBadge(h.tvOtherRoleBadge, role);
                    h.tvOtherRoleBadge.setVisibility(View.VISIBLE);
                    h.boxOtherBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_admin);
                    h.tvOtherText.setTextColor(
                            ContextCompat.getColor(h.itemView.getContext(), R.color.severity_advisory_text));
                } else if (isMeteorologist) {
                    applyOfficialRoleBadge(h.tvOtherRoleBadge, role);
                    h.tvOtherRoleBadge.setVisibility(View.VISIBLE);
                    h.boxOtherBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_meteorologist);
                    h.tvOtherText.setTextColor(
                            ContextCompat.getColor(h.itemView.getContext(), R.color.meteorologist_badge_text));
                } else {
                    h.tvOtherRoleBadge.setVisibility(View.GONE);
                    h.boxOtherBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_other);
                    h.tvOtherText.setTextColor(
                            ContextCompat.getColor(h.itemView.getContext(), R.color.md_on_surface));
                }
            }

            View.OnLongClickListener longClick = v -> {
                if (isMine || canModerate) {
                    longPressListener.onLongPress(m);
                    return true;
                }
                return false;
            };
            h.itemView.setOnLongClickListener(longClick);
            h.boxOtherBubble.setOnLongClickListener(longClick);
            h.boxMineBubble.setOnLongClickListener(longClick);
        }

        private void applyOfficialRoleBadge(@NonNull TextView badge, @NonNull String role) {
            if ("SUPER_ADMIN".equals(role)) {
                badge.setText("★ " + badge.getContext().getString(R.string.live_chat_badge_super_admin));
                badge.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#B45309")));
                badge.setTextColor(Color.WHITE);
            } else if ("ADMIN".equals(role)) {
                badge.setText("★ " + badge.getContext().getString(R.string.live_chat_badge_admin));
                badge.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#D97706")));
                badge.setTextColor(Color.WHITE);
            } else {
                badge.setText("✓ " + badge.getContext().getString(R.string.live_chat_badge_meteorologist));
                badge.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#0284C7")));
                badge.setTextColor(Color.WHITE);
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final View layoutOther, layoutMine, boxOtherBubble, boxMineBubble;
            final TextView tvOtherAvatar, tvOtherName, tvOtherRoleBadge, tvOtherTime, tvOtherLocation, tvOtherText;
            final TextView tvMineRoleBadge, tvMineTime, tvMineText;

            VH(@NonNull View itemView) {
                super(itemView);
                layoutOther = itemView.findViewById(R.id.layout_other_msg);
                layoutMine = itemView.findViewById(R.id.layout_mine_msg);
                boxOtherBubble = itemView.findViewById(R.id.box_other_bubble);
                boxMineBubble = itemView.findViewById(R.id.box_mine_bubble);
                tvOtherAvatar = itemView.findViewById(R.id.tv_other_avatar);
                tvOtherName = itemView.findViewById(R.id.tv_other_name);
                tvOtherRoleBadge = itemView.findViewById(R.id.tv_other_role_badge);
                tvOtherTime = itemView.findViewById(R.id.tv_other_time);
                tvOtherLocation = itemView.findViewById(R.id.tv_other_location);
                tvOtherText = itemView.findViewById(R.id.tv_other_text);
                tvMineRoleBadge = itemView.findViewById(R.id.tv_mine_role_badge);
                tvMineTime = itemView.findViewById(R.id.tv_mine_time);
                tvMineText = itemView.findViewById(R.id.tv_mine_text);
            }
        }
    }
}
