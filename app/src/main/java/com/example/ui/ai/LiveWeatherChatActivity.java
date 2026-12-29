package com.example.ui.ai;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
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

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Real-time Community Live Chat for Kaktarua WeatherBird.
 * - True real-time online presence (lifecycle + heartbeat + 65s expiry).
 * - Zero-permission photo sharing via Android Photo Picker (PickVisualMedia).
 * - Message reporting directly to Admin Moderation queue.
 */
public class LiveWeatherChatActivity extends AppCompatActivity {

    private static final int CHAT_HISTORY_LIMIT = 80;
    private static final int MAX_MESSAGE_LENGTH = 400;
    private static final int COUNTER_REVEAL_THRESHOLD = 300;
    private static final long GROUP_WINDOW_MS = 5 * 60 * 1000L;
    private static final long PRESENCE_HEARTBEAT_MS = 25_000L;
    private static final long PRESENCE_SWEEP_MS = 15_000L;
    private static final long PRESENCE_EXPIRY_MS = 65_000L;
    private static final int MAX_PHOTO_DIM_PX = 720;
    private static final int MAX_PHOTO_RAW_BYTES = 135_000;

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
    private ListenerRegistration presenceRegistration;
    private ObjectAnimator liveDotPulse;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService imageExecutor = Executors.newSingleThreadExecutor();
    private final List<CloudModels.LiveChatMessage> rawMessages = new ArrayList<>();
    private final List<CloudModels.LiveChatPresence> rawPresence = new ArrayList<>();
    private final List<String> currentOnlineNames = new ArrayList<>();

    private String currentUserRole = "USER";
    private String currentUserId = "";
    private boolean isBn = true;
    private boolean isScreenActive = false;
    private boolean sending = false;
    private boolean processingPhoto = false;
    private boolean initialLoadDone = false;
    private boolean jumpButtonVisible = false;
    private boolean lastSendActiveState = false;
    @Nullable private String pendingImageBase64 = null;
    @Nullable private Bitmap pendingImagePreview = null;

    private final Runnable presenceHeartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isScreenActive || isFinishing() || isDestroyed()) return;
            if (firestore != null && firestore.isSignedIn()) {
                firestore.setLiveChatPresenceActive();
            }
            mainHandler.postDelayed(this, PRESENCE_HEARTBEAT_MS);
        }
    };

    private final Runnable presenceSweepRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isScreenActive || isFinishing() || isDestroyed()) return;
            updateHeaderParticipants();
            mainHandler.postDelayed(this, PRESENCE_SWEEP_MS);
        }
    };

    private final ActivityResultLauncher<PickVisualMediaRequest> photoPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) {
                    prepareSelectedPhoto(uri);
                }
            });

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
        binding.layoutOnlineParticipants.setOnClickListener(v -> showOnlineParticipantsDialog());

        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(true);
        binding.rvLiveChat.setLayoutManager(lm);
        binding.rvLiveChat.setItemAnimator(null); // Crisp, zero-jitter live updates
        adapter = new LiveChatAdapter(isBn, this::onMessageLongPressed, this::showFullPhotoDialog);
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
    protected void onResume() {
        super.onResume();
        isScreenActive = true;
        startPresenceTracking();
    }

    @Override
    protected void onPause() {
        isScreenActive = false;
        stopPresenceTracking(true);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        isScreenActive = false;
        stopPresenceTracking(true);
        if (liveDotPulse != null) {
            liveDotPulse.cancel();
            liveDotPulse = null;
        }
        detachChatListener();
        detachPresenceListener();
        imageExecutor.shutdownNow();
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
        binding.btnAttachPhoto.setOnClickListener(v -> launchPhotoPicker());
        binding.btnRemovePhoto.setOnClickListener(v -> clearPendingPhoto());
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

    private void launchPhotoPicker() {
        if (!firestore.isSignedIn()) {
            Toast.makeText(this, R.string.live_chat_signin_required, Toast.LENGTH_SHORT).show();
            signInForChat();
            return;
        }
        if (sending || processingPhoto) return;
        photoPickerLauncher.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
    }

    private void prepareSelectedPhoto(@NonNull Uri uri) {
        processingPhoto = true;
        binding.layoutPhotoPreview.setVisibility(View.VISIBLE);
        binding.tvPendingPhotoLabel.setText(R.string.live_chat_photo_processing);
        updateComposerState();

        imageExecutor.execute(() -> {
            Bitmap scaled = null;
            String base64 = null;
            try {
                scaled = decodeAndScaleBitmap(uri, MAX_PHOTO_DIM_PX);
                if (scaled != null) {
                    base64 = compressBitmapToBase64(scaled, MAX_PHOTO_RAW_BYTES);
                }
            } catch (Exception ignored) {
            }
            final Bitmap finalBitmap = scaled;
            final String finalBase64 = base64;
            mainHandler.post(() -> {
                processingPhoto = false;
                if (isFinishing() || isDestroyed() || binding == null) return;
                if (finalBitmap != null && finalBase64 != null && !finalBase64.isEmpty()) {
                    pendingImagePreview = finalBitmap;
                    pendingImageBase64 = finalBase64;
                    binding.imgPendingPhoto.setImageBitmap(finalBitmap);
                    binding.tvPendingPhotoLabel.setText(R.string.live_chat_photo_ready);
                    binding.layoutPhotoPreview.setVisibility(View.VISIBLE);
                } else {
                    clearPendingPhoto();
                    Toast.makeText(this, R.string.live_chat_photo_error, Toast.LENGTH_SHORT).show();
                }
                updateComposerState();
            });
        });
    }

    private void clearPendingPhoto() {
        pendingImageBase64 = null;
        pendingImagePreview = null;
        if (binding != null) {
            binding.imgPendingPhoto.setImageDrawable(null);
            binding.layoutPhotoPreview.setVisibility(View.GONE);
        }
        updateComposerState();
    }

    @Nullable
    private Bitmap decodeAndScaleBitmap(@NonNull Uri uri, int maxDim) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            BitmapFactory.decodeStream(is, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

        int sampleSize = 1;
        while ((bounds.outWidth / sampleSize) > maxDim * 2 || (bounds.outHeight / sampleSize) > maxDim * 2) {
            sampleSize *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        Bitmap decoded;
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) return null;
            decoded = BitmapFactory.decodeStream(is, null, opts);
        }
        if (decoded == null) return null;

        int w = decoded.getWidth();
        int h = decoded.getHeight();
        float scale = Math.min(1f, (float) maxDim / Math.max(w, h));
        if (scale < 1f) {
            int newW = Math.max(1, Math.round(w * scale));
            int newH = Math.max(1, Math.round(h * scale));
            Bitmap resized = Bitmap.createScaledBitmap(decoded, newW, newH, true);
            if (resized != decoded) decoded.recycle();
            return resized;
        }
        return decoded;
    }

    @Nullable
    private String compressBitmapToBase64(@NonNull Bitmap bmp, int maxRawBytes) {
        int[] qualities = {74, 58, 44, 32};
        for (int q : qualities) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.JPEG, q, baos);
            byte[] bytes = baos.toByteArray();
            if (bytes.length <= maxRawBytes || q == qualities[qualities.length - 1]) {
                return Base64.encodeToString(bytes, Base64.NO_WRAP);
            }
        }
        return null;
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

        boolean hasPhoto = pendingImageBase64 != null && !pendingImageBase64.isEmpty();
        boolean canSend = firestore.isSignedIn() && !sending && !processingPhoto && (!trimmed.isEmpty() || hasPhoto);
        binding.btnSendLive.setEnabled(!sending && !processingPhoto);
        binding.btnAttachPhoto.setEnabled(firestore.isSignedIn() && !sending && !processingPhoto);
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
        binding.btnAttachPhoto.setEnabled(signedIn);
        updateComposerState();

        if (!signedIn) {
            binding.progressLoading.setVisibility(View.GONE);
            binding.layoutEmptyState.setVisibility(View.VISIBLE);
            rawPresence.clear();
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
        if (isScreenActive) {
            startPresenceTracking();
        }
    }

    private void startPresenceTracking() {
        if (!firestore.isSignedIn()) {
            updateHeaderParticipants();
            return;
        }
        mainHandler.removeCallbacks(presenceHeartbeatRunnable);
        mainHandler.removeCallbacks(presenceSweepRunnable);
        firestore.setLiveChatPresenceActive();
        mainHandler.postDelayed(presenceHeartbeatRunnable, PRESENCE_HEARTBEAT_MS);
        mainHandler.postDelayed(presenceSweepRunnable, PRESENCE_SWEEP_MS);

        if (presenceRegistration == null) {
            presenceRegistration = firestore.observeLiveChatPresence(
                    new FirestoreRepository.Callback<List<CloudModels.LiveChatPresence>>() {
                        @Override
                        public void onSuccess(List<CloudModels.LiveChatPresence> list) {
                            if (isFinishing() || isDestroyed()) return;
                            rawPresence.clear();
                            if (list != null) rawPresence.addAll(list);
                            updateHeaderParticipants();
                        }

                        @Override
                        public void onError(String message) {
                            if (!isFinishing() && !isDestroyed()) {
                                updateHeaderParticipants();
                            }
                        }
                    });
        }
        updateHeaderParticipants();
    }

    private void stopPresenceTracking(boolean clearCloudDoc) {
        mainHandler.removeCallbacks(presenceHeartbeatRunnable);
        mainHandler.removeCallbacks(presenceSweepRunnable);
        if (clearCloudDoc && firestore != null && firestore.isSignedIn()) {
            firestore.clearLiveChatPresence();
        }
    }

    private void detachPresenceListener() {
        if (presenceRegistration != null) {
            presenceRegistration.remove();
            presenceRegistration = null;
        }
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
        if (binding == null) return;
        long now = System.currentTimeMillis();
        Map<String, String> onlineUsers = new LinkedHashMap<>();

        // Always include the current signed-in user while this screen is actively resumed
        if (isScreenActive && firestore.isSignedIn()) {
            FirebaseUser me = FirebaseAuth.getInstance().getCurrentUser();
            if (me != null && me.getUid() != null) {
                String myName = (me.getDisplayName() != null && !me.getDisplayName().trim().isEmpty())
                        ? me.getDisplayName().trim() : "Kaktarua Member";
                onlineUsers.put(me.getUid(), myName);
            }
        }

        for (CloudModels.LiveChatPresence p : rawPresence) {
            if (p == null || !p.active) continue;
            String uid = (p.userId != null && !p.userId.trim().isEmpty()) ? p.userId.trim() : p.id;
            if (uid == null || uid.isEmpty()) continue;

            long seenMillis = p.lastSeenAt != null ? p.lastSeenAt.toDate().getTime() : p.lastSeenMillis;
            if (seenMillis <= 0L) seenMillis = p.lastSeenMillis;
            // Drop stale presence documents from force-closed or offline devices automatically
            if (seenMillis > 0L && (now - seenMillis) <= PRESENCE_EXPIRY_MS) {
                String name = (p.displayName != null && !p.displayName.trim().isEmpty())
                        ? p.displayName.trim() : "Kaktarua Member";
                onlineUsers.put(uid, name);
            }
        }

        currentOnlineNames.clear();
        currentOnlineNames.addAll(onlineUsers.values());

        int count = onlineUsers.size();
        String formatted = getString(R.string.live_chat_members_online_fmt, count);
        binding.tvParticipantCount.setText(isBn ? toBanglaDigits(formatted) : formatted);

        int headerBg = ContextCompat.getColor(this, R.color.chat_header_bg);
        int ringStrokePx = Math.round(1.5f * getResources().getDisplayMetrics().density);

        TextView[] slots = {binding.tvStackAvatar1, binding.tvStackAvatar2, binding.tvStackAvatar3};
        if (onlineUsers.isEmpty()) {
            binding.layoutAvatarStack.setVisibility(View.GONE);
            for (TextView slot : slots) {
                slot.setVisibility(View.GONE);
            }
            return;
        }

        binding.layoutAvatarStack.setVisibility(View.VISIBLE);
        int slotIdx = 0;
        for (Map.Entry<String, String> entry : onlineUsers.entrySet()) {
            if (slotIdx >= slots.length) break;
            int colorIdx = Math.abs(entry.getKey().hashCode()) % AVATAR_BG_COLORS.length;
            slots[slotIdx].setText(extractInitials(entry.getValue()));
            slots[slotIdx].setTextColor(AVATAR_TEXT_COLORS[colorIdx]);
            slots[slotIdx].setBackground(createRingAvatarDrawable(AVATAR_BG_COLORS[colorIdx], headerBg, ringStrokePx));
            slots[slotIdx].setVisibility(View.VISIBLE);
            slotIdx++;
        }
        for (int i = slotIdx; i < slots.length; i++) {
            slots[i].setVisibility(View.GONE);
        }
    }

    private void showOnlineParticipantsDialog() {
        updateHeaderParticipants();
        if (currentOnlineNames.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < currentOnlineNames.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append("●  ").append(currentOnlineNames.get(i));
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.live_chat_online_users_title)
                        + " (" + (isBn ? toBanglaDigits(String.valueOf(currentOnlineNames.size())) : currentOnlineNames.size()) + ")")
                .setMessage(sb.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private static GradientDrawable createRingAvatarDrawable(int fillColor, int ringColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fillColor);
        d.setStroke(strokePx, ringColor);
        return d;
    }

    private void sendMessage() {
        if (sending || processingPhoto) return;
        if (!firestore.isSignedIn()) {
            Toast.makeText(this, R.string.live_chat_signin_required, Toast.LENGTH_SHORT).show();
            signInForChat();
            return;
        }
        String text = binding.etLiveMessage.getText() != null
                ? binding.etLiveMessage.getText().toString().trim() : "";
        String imageToSend = pendingImageBase64;
        if (text.isEmpty() && (imageToSend == null || imageToSend.isEmpty())) return;

        sending = true;
        updateComposerState();
        String activeLoc = prefs.getActiveLocationName();

        firestore.sendLiveChatMessage(text, imageToSend, currentUserRole, activeLoc, new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String docId) {
                if (isFinishing() || isDestroyed()) return;
                sending = false;
                binding.etLiveMessage.setText("");
                clearPendingPhoto();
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
        boolean hasText = msg.text != null && !msg.text.trim().isEmpty();
        boolean canDelete = (isMine || isAdmin) && msg.id != null && !msg.id.isEmpty();
        boolean canReport = firestore.isSignedIn() && msg.id != null && !msg.id.isEmpty();

        List<String> actions = new ArrayList<>();
        List<String> actionKeys = new ArrayList<>();
        if (hasText) {
            actions.add(getString(R.string.live_chat_copy_btn));
            actionKeys.add("COPY");
        }
        if (canReport) {
            actions.add(getString(R.string.live_chat_report_btn));
            actionKeys.add("REPORT");
        }
        if (canDelete) {
            actions.add(getString(R.string.live_chat_delete_btn));
            actionKeys.add("DELETE");
        }
        if (actions.isEmpty()) return;

        new MaterialAlertDialogBuilder(this)
                .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                    if (which < 0 || which >= actionKeys.size()) return;
                    String key = actionKeys.get(which);
                    if ("COPY".equals(key)) {
                        copyMessageText(msg.text);
                    } else if ("REPORT".equals(key)) {
                        showReportToAdminDialog(msg);
                    } else if ("DELETE".equals(key)) {
                        confirmDeleteMessage(msg);
                    }
                })
                .show();
    }

    private void showReportToAdminDialog(@NonNull CloudModels.LiveChatMessage msg) {
        final String[] reasons = {
                getString(R.string.live_chat_report_reason_spam),
                getString(R.string.live_chat_report_reason_abusive),
                getString(R.string.live_chat_report_reason_misleading),
                getString(R.string.live_chat_report_reason_inappropriate_photo)
        };
        final int[] selectedIndex = {0};

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(20 * getResources().getDisplayMetrics().density);
        int padV = Math.round(8 * getResources().getDisplayMetrics().density);
        container.setPadding(padH, padV, padH, 0);

        EditText noteInput = new EditText(this);
        noteInput.setHint(R.string.live_chat_report_note_hint);
        noteInput.setMaxLines(3);
        container.addView(noteInput);

        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.live_chat_report_title)
                .setSingleChoiceItems(reasons, 0, (dialog, which) -> selectedIndex[0] = which)
                .setView(container)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.live_chat_report_submit, (dialog, which) -> {
                    String baseReason = reasons[selectedIndex[0]];
                    String extraNote = noteInput.getText() != null ? noteInput.getText().toString().trim() : "";
                    String finalReason = extraNote.isEmpty() ? baseReason : (baseReason + " — " + extraNote);
                    firestore.reportLiveChatMessage(msg, finalReason, new FirestoreRepository.Callback<String>() {
                        @Override
                        public void onSuccess(String reportId) {
                            if (!isFinishing() && !isDestroyed()) {
                                Toast.makeText(LiveWeatherChatActivity.this,
                                        R.string.live_chat_report_sent, Toast.LENGTH_LONG).show();
                            }
                        }

                        @Override
                        public void onError(String message) {
                            if (!isFinishing() && !isDestroyed()) {
                                Toast.makeText(LiveWeatherChatActivity.this, message, Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                })
                .show();
    }

    private void showFullPhotoDialog(@NonNull Bitmap bmp, @Nullable String caption) {
        FrameLayout wrapper = new FrameLayout(this);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        wrapper.setPadding(pad, pad, pad, pad);
        ImageView fullView = new ImageView(this);
        fullView.setAdjustViewBounds(true);
        fullView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        fullView.setImageBitmap(bmp);
        fullView.setContentDescription(getString(R.string.live_chat_photo_desc));
        wrapper.addView(fullView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setView(wrapper)
                .setPositiveButton(R.string.dev_close_btn, null);
        if (caption != null && !caption.trim().isEmpty()) {
            builder.setMessage(caption.trim());
        }
        builder.show();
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

    private interface PhotoClickListener {
        void onPhotoClick(@NonNull Bitmap bitmap, @Nullable String caption);
    }

    private static final class LiveChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<ChatRow> rows = new ArrayList<>();
        private final boolean isBn;
        private final LongPressListener longPressListener;
        private final PhotoClickListener photoClickListener;
        private final SimpleDateFormat timeFmt = new SimpleDateFormat("h:mm a", Locale.US);
        private final LruCache<String, Bitmap> bitmapCache = new LruCache<>(24);
        private String currentUserId = "";
        private boolean canModerate = false;

        LiveChatAdapter(boolean isBn, LongPressListener longPressListener, PhotoClickListener photoClickListener) {
            this.isBn = isBn;
            this.longPressListener = longPressListener;
            this.photoClickListener = photoClickListener;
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
                            && Objects.equals(a.message.imageData, b.message.imageData)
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

        @Nullable
        private Bitmap decodeCachedImage(@NonNull CloudModels.LiveChatMessage m) {
            if (m.imageData == null || m.imageData.trim().isEmpty()) return null;
            String key = (m.id != null && !m.id.isEmpty()) ? m.id : String.valueOf(m.imageData.hashCode());
            Bitmap cached = bitmapCache.get(key);
            if (cached != null && !cached.isRecycled()) return cached;
            try {
                byte[] bytes = Base64.decode(m.imageData, Base64.DEFAULT);
                Bitmap decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (decoded != null) {
                    bitmapCache.put(key, decoded);
                }
                return decoded;
            } catch (Exception ignored) {
                return null;
            }
        }

        private void bindPhotoSection(@NonNull View cardPhoto, @NonNull ImageView imgView,
                                      @NonNull TextView textView, @NonNull CloudModels.LiveChatMessage m,
                                      float density) {
            Bitmap bmp = decodeCachedImage(m);
            String text = m.text != null ? m.text.trim() : "";
            if (bmp != null) {
                cardPhoto.setVisibility(View.VISIBLE);
                imgView.setImageBitmap(bmp);
                cardPhoto.setOnClickListener(v -> photoClickListener.onPhotoClick(bmp, text));
                cardPhoto.setOnLongClickListener(v -> {
                    longPressListener.onLongPress(m);
                    return true;
                });
                if (text.isEmpty()) {
                    textView.setVisibility(View.GONE);
                } else {
                    textView.setVisibility(View.VISIBLE);
                    textView.setPadding(0, Math.round(7 * density), 0, 0);
                }
            } else {
                cardPhoto.setVisibility(View.GONE);
                imgView.setImageDrawable(null);
                cardPhoto.setOnClickListener(null);
                textView.setVisibility(View.VISIBLE);
                textView.setPadding(0, 0, 0, 0);
            }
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
                bindPhotoSection(h.cardMinePhoto, h.imgMinePhoto, h.tvMineText, m, density);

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
                bindPhotoSection(h.cardOtherPhoto, h.imgOtherPhoto, h.tvOtherText, m, density);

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
            final View boxOtherBubble, boxMineBubble, cardOtherPhoto, cardMinePhoto;
            final ImageView imgOtherPhoto, imgMinePhoto;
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
                cardOtherPhoto = itemView.findViewById(R.id.card_other_photo);
                cardMinePhoto = itemView.findViewById(R.id.card_mine_photo);
                imgOtherPhoto = itemView.findViewById(R.id.img_other_photo);
                imgMinePhoto = itemView.findViewById(R.id.img_mine_photo);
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
