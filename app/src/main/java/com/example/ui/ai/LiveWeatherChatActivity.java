package com.example.ui.ai;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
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
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.DiffUtil;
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
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Real-time Community Live Chat for Kaktarua WeatherBird.
 * - Clean, minimal, distraction-free messaging experience for weather updates across Bangladesh.
 * - Consecutive sender grouping, smart Today/Yesterday date chips, and DiffUtil-backed updates.
 * - Official Admin / Super Admin / Meteorologist posts carry verified server-enforced tags.
 */
public class LiveWeatherChatActivity extends AppCompatActivity {

    private static final int CHAT_HISTORY_LIMIT = 80;
    private static final int MAX_MESSAGE_LENGTH = 400;
    private static final int COUNTER_REVEAL_THRESHOLD = 300;
    private static final long GROUP_WINDOW_MS = 5 * 60 * 1000L;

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
    private ObjectAnimator liveDotPulse;

    private final List<CloudModels.LiveChatMessage> rawMessages = new ArrayList<>();
    private String currentUserRole = "USER";
    private String currentUserId = "";
    private boolean isBn = true;
    private boolean sending = false;
    private boolean initialLoadDone = false;
    private boolean jumpButtonVisible = false;
    private boolean lastSendActiveState = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        binding = ActivityLiveWeatherChatBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        applyEdgeToEdgeInsets();

        prefs = new PreferencesManager(this);
        isBn = prefs.isBengali();
        firestore = WeatherRepository.getInstance(this).getFirestore();

        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnChatInfo.setOnClickListener(v -> showGuidelinesDialog());
        binding.btnSigninChat.setOnClickListener(v -> signInForChat());
        binding.btnJumpLatest.setOnClickListener(v -> scrollToLatest(true));

        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true);
        binding.rvLiveChat.setLayoutManager(lm);
        binding.rvLiveChat.setItemAnimator(null); // Crisp, zero-jitter live updates
        adapter = new LiveChatAdapter(isBn, this::onMessageLongPressed);
        binding.rvLiveChat.setAdapter(adapter);
        binding.rvLiveChat.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                updateJumpToLatestVisibility();
            }
        });

        startLiveDotPulse();
        setupComposer();
        refreshAuthStateAndAttachListener();
    }

    @Override
    protected void onDestroy() {
        if (liveDotPulse != null) {
            liveDotPulse.cancel();
            liveDotPulse = null;
        }
        detachChatListener();
        super.onDestroy();
    }

    private void applyEdgeToEdgeInsets() {
        final int headerTopBase = binding.headerBar.getPaddingTop();
        final int headerStartBase = binding.headerBar.getPaddingStart();
        final int headerEndBase = binding.headerBar.getPaddingEnd();
        final int headerBottomBase = binding.headerBar.getPaddingBottom();

        final int bottomTopBase = binding.bottomBar.getPaddingTop();
        final int bottomStartBase = binding.bottomBar.getPaddingStart();
        final int bottomEndBase = binding.bottomBar.getPaddingEnd();
        final int bottomBottomBase = binding.bottomBar.getPaddingBottom();

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout, (v, insets) -> {
            Insets statusBars = insets.getInsets(WindowInsetsCompat.Type.statusBars());
            Insets navAndIme = insets.getInsets(WindowInsetsCompat.Type.navigationBars() | WindowInsetsCompat.Type.ime());

            binding.headerBar.setPaddingRelative(
                    headerStartBase + statusBars.left,
                    headerTopBase + statusBars.top,
                    headerEndBase + statusBars.right,
                    headerBottomBase
            );
            binding.bottomBar.setPaddingRelative(
                    bottomStartBase + navAndIme.left,
                    bottomTopBase,
                    bottomEndBase + navAndIme.right,
                    bottomBottomBase + navAndIme.bottom
            );
            return insets;
        });
    }

    private void startLiveDotPulse() {
        liveDotPulse = ObjectAnimator.ofFloat(binding.viewLiveDot, View.ALPHA, 1f, 0.35f);
        liveDotPulse.setDuration(950);
        liveDotPulse.setRepeatMode(ValueAnimator.REVERSE);
        liveDotPulse.setRepeatCount(ValueAnimator.INFINITE);
        liveDotPulse.start();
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
                updateComposerState();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        updateComposerState();
    }

    private void updateComposerState() {
        if (binding == null) return;
        String raw = binding.etLiveMessage.getText() != null
                ? binding.etLiveMessage.getText().toString() : "";
        String trimmed = raw.trim();
        int len = raw.length();

        if (len >= COUNTER_REVEAL_THRESHOLD) {
            String counterText = len + "/" + MAX_MESSAGE_LENGTH;
            binding.tvCharCounter.setText(isBn ? toBanglaDigits(counterText) : counterText);
            binding.tvCharCounter.setTextColor(ContextCompat.getColor(this,
                    len >= MAX_MESSAGE_LENGTH - 20 ? R.color.severity_warning_text : R.color.md_on_surface_variant));
            binding.tvCharCounter.setVisibility(View.VISIBLE);
        } else {
            binding.tvCharCounter.setVisibility(View.GONE);
        }

        boolean canSend = firestore.isSignedIn() && !sending && !trimmed.isEmpty();
        binding.btnSendLive.setEnabled(!sending);
        binding.progressSending.setVisibility(sending ? View.VISIBLE : View.GONE);
        binding.btnSendLive.setImageDrawable(sending ? null : ContextCompat.getDrawable(this, R.drawable.ic_arrow_upward));

        int bgColor = ContextCompat.getColor(this,
                (canSend || sending) ? R.color.chat_send_active_bg : R.color.chat_send_inactive_bg);
        int fgColor = (canSend || sending)
                ? Color.WHITE
                : ContextCompat.getColor(this, R.color.chat_send_inactive_fg);

        binding.btnSendLive.setBackgroundTintList(ColorStateList.valueOf(bgColor));
        binding.btnSendLive.setImageTintList(ColorStateList.valueOf(fgColor));

        if (canSend != lastSendActiveState) {
            lastSendActiveState = canSend;
            if (canSend) {
                binding.btnSendLive.animate().scaleX(1.06f).scaleY(1.06f).setDuration(90)
                        .withEndAction(() -> binding.btnSendLive.animate().scaleX(1f).scaleY(1f).setDuration(90).start())
                        .start();
            }
        }
    }

    private void refreshAuthStateAndAttachListener() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        boolean signedIn = user != null && user.getUid() != null && !user.getUid().trim().isEmpty();
        currentUserId = signedIn ? user.getUid() : "";
        adapter.setCurrentUserId(currentUserId);

        binding.layoutSigninBanner.setVisibility(signedIn ? View.GONE : View.VISIBLE);
        binding.etLiveMessage.setEnabled(signedIn);
        updateComposerState();

        if (!signedIn) {
            binding.progressLoading.setVisibility(View.GONE);
            binding.layoutEmptyState.setVisibility(View.VISIBLE);
            updateHeaderParticipants();
            return;
        }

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
        binding.progressLoading.setVisibility(rawMessages.isEmpty() ? View.VISIBLE : View.GONE);
        chatRegistration = firestore.observeLiveChatMessages(CHAT_HISTORY_LIMIT,
                new FirestoreRepository.Callback<List<CloudModels.LiveChatMessage>>() {
                    @Override
                    public void onSuccess(List<CloudModels.LiveChatMessage> list) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.progressLoading.setVisibility(View.GONE);

                        boolean shouldAutoScroll = !initialLoadDone || isNearBottom();
                        int prevCount = rawMessages.size();
                        rawMessages.clear();
                        if (list != null) {
                            rawMessages.addAll(list);
                        }

                        List<ChatRow> displayRows = buildDisplayRows(rawMessages);
                        adapter.submitRows(displayRows);
                        binding.layoutEmptyState.setVisibility(rawMessages.isEmpty() ? View.VISIBLE : View.GONE);
                        updateHeaderParticipants();

                        if (!displayRows.isEmpty() && (shouldAutoScroll || rawMessages.size() > prevCount)) {
                            scrollToLatest(false);
                        } else {
                            updateJumpToLatestVisibility();
                        }
                        initialLoadDone = true;
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.progressLoading.setVisibility(View.GONE);
                        binding.layoutEmptyState.setVisibility(rawMessages.isEmpty() ? View.VISIBLE : View.GONE);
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

    private List<ChatRow> buildDisplayRows(@NonNull List<CloudModels.LiveChatMessage> source) {
        List<ChatRow> rows = new ArrayList<>();
        if (source.isEmpty()) return rows;

        SimpleDateFormat dayKeyFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        SimpleDateFormat dateChipFmt = new SimpleDateFormat("d MMM", Locale.US);
        Calendar nowCal = Calendar.getInstance();
        String todayKey = dayKeyFmt.format(nowCal.getTime());
        nowCal.add(Calendar.DAY_OF_YEAR, -1);
        String yesterdayKey = dayKeyFmt.format(nowCal.getTime());

        String lastDayKey = null;
        CloudModels.LiveChatMessage prevMsg = null;

        for (CloudModels.LiveChatMessage msg : source) {
            if (msg == null) continue;
            Date createdDate = msg.createdAt != null ? msg.createdAt.toDate() : new Date();
            String dayKey = dayKeyFmt.format(createdDate);

            if (!dayKey.equals(lastDayKey)) {
                String chipLabel;
                if (dayKey.equals(todayKey)) {
                    chipLabel = getString(R.string.live_chat_date_today);
                } else if (dayKey.equals(yesterdayKey)) {
                    chipLabel = getString(R.string.live_chat_date_yesterday);
                } else {
                    String formatted = dateChipFmt.format(createdDate);
                    chipLabel = isBn ? toBanglaDigits(formatted) : formatted;
                }
                rows.add(ChatRow.dateHeader(dayKey, chipLabel));
                lastDayKey = dayKey;
                prevMsg = null;
            }

            boolean grouped = false;
            if (prevMsg != null) {
                boolean sameSender = !safeStr(prevMsg.userId).isEmpty()
                        && safeStr(prevMsg.userId).equals(safeStr(msg.userId));
                boolean sameRole = safeStr(prevMsg.senderRole).equals(safeStr(msg.senderRole));
                long prevTime = prevMsg.createdAt != null ? prevMsg.createdAt.toDate().getTime() : 0L;
                long curTime = createdDate.getTime();
                boolean withinWindow = prevTime > 0 && Math.abs(curTime - prevTime) <= GROUP_WINDOW_MS;
                grouped = sameSender && sameRole && withinWindow;
            }

            rows.add(ChatRow.message(msg, grouped));
            prevMsg = msg;
        }
        return rows;
    }

    private boolean isNearBottom() {
        RecyclerView.LayoutManager lm = binding.rvLiveChat.getLayoutManager();
        int total = adapter.getItemCount();
        if (!(lm instanceof LinearLayoutManager) || total == 0) return true;
        int lastVisible = ((LinearLayoutManager) lm).findLastVisibleItemPosition();
        return lastVisible >= total - 3;
    }

    private void scrollToLatest(boolean smooth) {
        int count = adapter.getItemCount();
        if (count <= 0) return;
        if (smooth) {
            binding.rvLiveChat.smoothScrollToPosition(count - 1);
        } else {
            binding.rvLiveChat.scrollToPosition(count - 1);
        }
        setJumpButtonVisible(false);
    }

    private void updateJumpToLatestVisibility() {
        boolean shouldShow = adapter.getItemCount() > 6 && !isNearBottom();
        setJumpButtonVisible(shouldShow);
    }

    private void setJumpButtonVisible(boolean show) {
        if (jumpButtonVisible == show) return;
        jumpButtonVisible = show;
        binding.btnJumpLatest.animate().cancel();
        if (show) {
            binding.btnJumpLatest.setAlpha(0f);
            binding.btnJumpLatest.setScaleX(0.82f);
            binding.btnJumpLatest.setScaleY(0.82f);
            binding.btnJumpLatest.setVisibility(View.VISIBLE);
            binding.btnJumpLatest.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(170)
                    .start();
        } else {
            binding.btnJumpLatest.animate()
                    .alpha(0f)
                    .scaleX(0.82f)
                    .scaleY(0.82f)
                    .setDuration(140)
                    .withEndAction(() -> binding.btnJumpLatest.setVisibility(View.GONE))
                    .start();
        }
    }

    private void updateHeaderParticipants() {
        Set<String> uniqueUsers = new LinkedHashSet<>();
        List<String> initialsList = new ArrayList<>();
        List<Integer> colorIdxList = new ArrayList<>();

        for (int i = rawMessages.size() - 1; i >= 0; i--) {
            CloudModels.LiveChatMessage m = rawMessages.get(i);
            if (m == null) continue;
            String key = (m.userId != null && !m.userId.isEmpty()) ? m.userId : m.senderName;
            if (key != null && uniqueUsers.add(key)) {
                initialsList.add(extractInitials(m.senderName));
                colorIdxList.add(Math.abs(key.hashCode()) % AVATAR_BG_COLORS.length);
            }
        }
        int count = Math.max(uniqueUsers.size(), firestore.isSignedIn() ? 1 : 0);
        String formatted = getString(R.string.live_chat_members_fmt, count);
        binding.tvParticipantCount.setText(isBn ? toBanglaDigits(formatted) : formatted);

        int headerBg = ContextCompat.getColor(this, R.color.chat_header_bg);
        int ringStrokePx = Math.round(1.5f * getResources().getDisplayMetrics().density);

        TextView[] slots = {binding.tvStackAvatar1, binding.tvStackAvatar2, binding.tvStackAvatar3};
        if (initialsList.isEmpty()) {
            String[] defaults = {"KW", "BD", "AI"};
            int[] defaultColors = {0, 1, 2};
            for (int i = 0; i < slots.length; i++) {
                slots[i].setText(defaults[i]);
                slots[i].setTextColor(AVATAR_TEXT_COLORS[defaultColors[i]]);
                slots[i].setBackground(createRingAvatarDrawable(AVATAR_BG_COLORS[defaultColors[i]], headerBg, ringStrokePx));
                slots[i].setVisibility(View.VISIBLE);
            }
        } else {
            for (int i = 0; i < slots.length; i++) {
                if (i < initialsList.size()) {
                    int idx = colorIdxList.get(i);
                    slots[i].setText(initialsList.get(i));
                    slots[i].setTextColor(AVATAR_TEXT_COLORS[idx]);
                    slots[i].setBackground(createRingAvatarDrawable(AVATAR_BG_COLORS[idx], headerBg, ringStrokePx));
                    slots[i].setVisibility(View.VISIBLE);
                } else {
                    slots[i].setVisibility(View.GONE);
                }
            }
        }
    }

    private static GradientDrawable createRingAvatarDrawable(int fillColor, int ringColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fillColor);
        d.setStroke(strokePx, ringColor);
        return d;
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
        updateComposerState();
        String activeLoc = prefs.getActiveLocationName();

        firestore.sendLiveChatMessage(text, currentUserRole, activeLoc, new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String docId) {
                if (isFinishing() || isDestroyed()) return;
                sending = false;
                binding.etLiveMessage.setText("");
                updateComposerState();
                scrollToLatest(false);
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                sending = false;
                updateComposerState();
                Toast.makeText(LiveWeatherChatActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void onMessageLongPressed(@NonNull CloudModels.LiveChatMessage msg) {
        boolean isMine = !currentUserId.isEmpty() && currentUserId.equals(msg.userId);
        boolean isAdmin = "SUPER_ADMIN".equals(currentUserRole) || "ADMIN".equals(currentUserRole);
        boolean canDelete = (isMine || isAdmin) && msg.id != null && !msg.id.isEmpty();

        List<String> actions = new ArrayList<>();
        actions.add(getString(R.string.live_chat_copy_btn));
        if (canDelete) {
            actions.add(getString(R.string.live_chat_delete_btn));
        }

        new MaterialAlertDialogBuilder(this)
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    if (which == 0) {
                        copyMessageText(msg.text);
                    } else if (which == 1 && canDelete) {
                        confirmDeleteMessage(msg);
                    }
                })
                .show();
    }

    private void copyMessageText(@Nullable String text) {
        if (text == null || text.trim().isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Kaktarua Community", text.trim()));
            Toast.makeText(this, R.string.live_chat_copied_toast, Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDeleteMessage(@NonNull CloudModels.LiveChatMessage msg) {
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

    private static String safeStr(@Nullable String s) {
        return s != null ? s : "";
    }

    private static String extractInitials(@Nullable String name) {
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
    // DISPLAY ROW MODEL & DIFFUTIL ADAPTER
    // =========================================================================

    private static final class ChatRow {
        static final int TYPE_DATE_HEADER = 0;
        static final int TYPE_MESSAGE = 1;

        final int type;
        final String stableId;
        final String dateLabel;
        final CloudModels.LiveChatMessage message;
        final boolean groupedWithPrev;

        private ChatRow(int type, String stableId, String dateLabel,
                        CloudModels.LiveChatMessage message, boolean groupedWithPrev) {
            this.type = type;
            this.stableId = stableId;
            this.dateLabel = dateLabel;
            this.message = message;
            this.groupedWithPrev = groupedWithPrev;
        }

        static ChatRow dateHeader(String dayKey, String label) {
            return new ChatRow(TYPE_DATE_HEADER, "date_" + dayKey, label, null, false);
        }

        static ChatRow message(CloudModels.LiveChatMessage msg, boolean groupedWithPrev) {
            String key = (msg.id != null && !msg.id.isEmpty())
                    ? msg.id
                    : (safeStr(msg.userId) + "_" + (msg.createdAt != null ? msg.createdAt.toDate().getTime() : 0L));
            return new ChatRow(TYPE_MESSAGE, "msg_" + key, null, msg, groupedWithPrev);
        }
    }

    private interface LongPressListener {
        void onLongPress(@NonNull CloudModels.LiveChatMessage msg);
    }

    private static final class LiveChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<ChatRow> rows = new ArrayList<>();
        private final boolean isBn;
        private final LongPressListener longPressListener;
        private final SimpleDateFormat timeFmt = new SimpleDateFormat("h:mm a", Locale.US);
        private String currentUserId = "";
        private boolean canModerate = false;

        LiveChatAdapter(boolean isBn, LongPressListener longPressListener) {
            this.isBn = isBn;
            this.longPressListener = longPressListener;
        }

        void setCurrentUserId(String uid) {
            String next = uid != null ? uid : "";
            if (!next.equals(this.currentUserId)) {
                this.currentUserId = next;
                notifyDataSetChanged();
            }
        }

        void setCanModerate(boolean canModerate) {
            this.canModerate = canModerate;
        }

        void submitRows(@NonNull List<ChatRow> newRows) {
            DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
                @Override
                public int getOldListSize() {
                    return rows.size();
                }

                @Override
                public int getNewListSize() {
                    return newRows.size();
                }

                @Override
                public boolean areItemsTheSame(int oldPos, int newPos) {
                    return Objects.equals(rows.get(oldPos).stableId, newRows.get(newPos).stableId);
                }

                @Override
                public boolean areContentsTheSame(int oldPos, int newPos) {
                    ChatRow a = rows.get(oldPos);
                    ChatRow b = newRows.get(newPos);
                    if (a.type != b.type || a.groupedWithPrev != b.groupedWithPrev) return false;
                    if (a.type == ChatRow.TYPE_DATE_HEADER) {
                        return Objects.equals(a.dateLabel, b.dateLabel);
                    }
                    return a.message != null && b.message != null
                            && Objects.equals(a.message.text, b.message.text)
                            && Objects.equals(a.message.senderName, b.message.senderName)
                            && Objects.equals(a.message.senderRole, b.message.senderRole)
                            && Objects.equals(a.message.locationName, b.message.locationName);
                }
            });
            rows.clear();
            rows.addAll(newRows);
            diff.dispatchUpdatesTo(this);
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position).type;
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == ChatRow.TYPE_DATE_HEADER) {
                return new DateVH(inflater.inflate(R.layout.item_live_chat_date_header, parent, false));
            }
            return new MessageVH(inflater.inflate(R.layout.item_live_chat_message, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ChatRow row = rows.get(position);
            if (holder instanceof DateVH) {
                ((DateVH) holder).tvDate.setText(row.dateLabel);
                return;
            }
            bindMessage((MessageVH) holder, row);
        }

        private void bindMessage(@NonNull MessageVH h, @NonNull ChatRow row) {
            CloudModels.LiveChatMessage m = row.message;
            if (m == null) return;

            Context ctx = h.itemView.getContext();
            float density = ctx.getResources().getDisplayMetrics().density;
            int topPad = Math.round((row.groupedWithPrev ? 2f : 9f) * density);
            int bottomPad = Math.round(2f * density);
            h.itemRoot.setPadding(0, topPad, 0, bottomPad);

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
                h.tvMineText.setText(m.text != null ? m.text : "");
                h.tvMineText.setTextColor(Color.WHITE);

                if (row.groupedWithPrev) {
                    h.layoutMineHeader.setVisibility(View.GONE);
                    h.boxMineBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_mine_grouped);
                } else {
                    h.layoutMineHeader.setVisibility(View.VISIBLE);
                    h.tvMineTime.setText(timeText);
                    if (isOfficial) {
                        applyOfficialRoleBadge(h.tvMineRoleBadge, role);
                        h.tvMineRoleBadge.setVisibility(View.VISIBLE);
                    } else {
                        h.tvMineRoleBadge.setVisibility(View.GONE);
                    }
                    h.boxMineBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_mine);
                }
            } else {
                h.layoutMine.setVisibility(View.GONE);
                h.layoutOther.setVisibility(View.VISIBLE);
                h.tvOtherText.setText(m.text != null ? m.text : "");

                String displayName = (m.senderName != null && !m.senderName.trim().isEmpty())
                        ? m.senderName.trim() : "Member";

                if (row.groupedWithPrev) {
                    h.tvOtherAvatar.setVisibility(View.INVISIBLE);
                    h.layoutOtherHeader.setVisibility(View.GONE);
                } else {
                    h.tvOtherAvatar.setVisibility(View.VISIBLE);
                    h.layoutOtherHeader.setVisibility(View.VISIBLE);
                    h.tvOtherName.setText(displayName);
                    h.tvOtherTime.setText(timeText);

                    if (m.locationName != null && !m.locationName.trim().isEmpty()) {
                        h.tvOtherLocation.setText(m.locationName.trim());
                        h.tvOtherLocation.setVisibility(View.VISIBLE);
                    } else {
                        h.tvOtherLocation.setVisibility(View.GONE);
                    }

                    h.tvOtherAvatar.setText(extractInitials(displayName));
                    if (isSuperAdmin || isAdmin) {
                        h.tvOtherAvatar.setBackgroundTintList(ColorStateList.valueOf(
                                ContextCompat.getColor(ctx, R.color.severity_advisory_bg)));
                        h.tvOtherAvatar.setTextColor(
                                ContextCompat.getColor(ctx, R.color.severity_advisory_text));
                    } else if (isMeteorologist) {
                        h.tvOtherAvatar.setBackgroundTintList(ColorStateList.valueOf(
                                ContextCompat.getColor(ctx, R.color.meteorologist_badge_bg)));
                        h.tvOtherAvatar.setTextColor(
                                ContextCompat.getColor(ctx, R.color.meteorologist_badge_text));
                    } else {
                        int idx = Math.abs((m.userId != null ? m.userId : displayName).hashCode()) % AVATAR_BG_COLORS.length;
                        h.tvOtherAvatar.setBackgroundTintList(ColorStateList.valueOf(AVATAR_BG_COLORS[idx]));
                        h.tvOtherAvatar.setTextColor(AVATAR_TEXT_COLORS[idx]);
                    }

                    if (isOfficial) {
                        applyOfficialRoleBadge(h.tvOtherRoleBadge, role);
                        h.tvOtherRoleBadge.setVisibility(View.VISIBLE);
                    } else {
                        h.tvOtherRoleBadge.setVisibility(View.GONE);
                    }
                }

                if (isSuperAdmin || isAdmin) {
                    h.boxOtherBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_admin);
                    h.tvOtherText.setTextColor(ContextCompat.getColor(ctx, R.color.chat_bubble_admin_text));
                } else if (isMeteorologist) {
                    h.boxOtherBubble.setBackgroundResource(R.drawable.bg_live_chat_bubble_meteorologist);
                    h.tvOtherText.setTextColor(ContextCompat.getColor(ctx, R.color.chat_bubble_met_text));
                } else {
                    h.boxOtherBubble.setBackgroundResource(row.groupedWithPrev
                            ? R.drawable.bg_live_chat_bubble_other_grouped
                            : R.drawable.bg_live_chat_bubble_other);
                    h.tvOtherText.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_surface));
                }
            }

            View.OnLongClickListener longClick = v -> {
                longPressListener.onLongPress(m);
                return true;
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
            return rows.size();
        }

        static final class DateVH extends RecyclerView.ViewHolder {
            final TextView tvDate;

            DateVH(@NonNull View itemView) {
                super(itemView);
                tvDate = itemView.findViewById(R.id.tv_date_header);
            }
        }

        static final class MessageVH extends RecyclerView.ViewHolder {
            final View itemRoot, layoutOther, layoutMine, layoutOtherHeader, layoutMineHeader;
            final View boxOtherBubble, boxMineBubble;
            final TextView tvOtherAvatar, tvOtherName, tvOtherRoleBadge, tvOtherTime, tvOtherLocation, tvOtherText;
            final TextView tvMineRoleBadge, tvMineTime, tvMineText;

            MessageVH(@NonNull View itemView) {
                super(itemView);
                itemRoot = itemView.findViewById(R.id.item_root);
                layoutOther = itemView.findViewById(R.id.layout_other_msg);
                layoutMine = itemView.findViewById(R.id.layout_mine_msg);
                layoutOtherHeader = itemView.findViewById(R.id.layout_other_header);
                layoutMineHeader = itemView.findViewById(R.id.layout_mine_header);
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
