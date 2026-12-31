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
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.LruCache;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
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
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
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
import java.util.HashMap;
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

    private static final String[] REACTION_KEYS = {
            "LOVE", "SAD", "CARE", "ANGRY", "DISLIKE", "LIKE"
    };
    private static final String[] REACTION_EMOJIS = {
            "❤️", "😢", "🤗", "😡", "👎", "👍"
    };
    private static final int[] REACTION_LABEL_RES = {
            R.string.live_chat_react_love,
            R.string.live_chat_react_sad,
            R.string.live_chat_react_care,
            R.string.live_chat_react_angry,
            R.string.live_chat_react_dislike,
            R.string.live_chat_react_like
    };

    private ActivityLiveWeatherChatBinding binding;
    private PreferencesManager prefs;
    private FirestoreRepository firestore;
    private LiveChatAdapter adapter;
    private ListenerRegistration chatRegistration;
    private ListenerRegistration presenceRegistration;
    private ListenerRegistration readReceiptsRegistration;
    private ObjectAnimator liveDotPulse;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService imageExecutor = Executors.newSingleThreadExecutor();
    private final List<CloudModels.LiveChatMessage> rawMessages = new ArrayList<>();
    private final List<CloudModels.LiveChatPresence> rawPresence = new ArrayList<>();
    private final List<CloudModels.LiveChatReadReceipt> rawReadReceipts = new ArrayList<>();
    private final Map<String, String> userPhotoMap = new HashMap<>();
    private final Map<String, String> userNameMap = new HashMap<>();
    private final List<String> currentOnlineNames = new ArrayList<>();

    private String currentUserRole = "USER";
    private String currentUserId = "";
    private String lastMarkedSeenMsgId = "";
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
        adapter = new LiveChatAdapter(
                isBn,
                this::onMessageLongPressed,
                this::showFullPhotoDialog,
                this::onReactionPillClicked,
                this::showSeenByDialog
        );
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
        markLatestMessageAsSeenIfNeeded();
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
        detachReadReceiptsListener();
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
        if (signedIn) {
            if (user.getPhotoUrl() != null) {
                String myPhoto = user.getPhotoUrl().toString().trim();
                if (myPhoto.startsWith("https://")) {
                    userPhotoMap.put(currentUserId, myPhoto);
                }
            }
            if (user.getDisplayName() != null && !user.getDisplayName().trim().isEmpty()) {
                userNameMap.put(currentUserId, user.getDisplayName().trim());
            }
        }
        adapter.setCurrentUserId(currentUserId);

        binding.layoutSigninBanner.setVisibility(signedIn ? View.GONE : View.VISIBLE);
        binding.etLiveMessage.setEnabled(signedIn);
        binding.btnAttachPhoto.setEnabled(signedIn);
        updateComposerState();

        if (!signedIn) {
            binding.progressLoading.setVisibility(View.GONE);
            binding.layoutEmptyState.setVisibility(View.VISIBLE);
            rawPresence.clear();
            rawReadReceipts.clear();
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
        attachReadReceiptsListener();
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
                            boolean photoChanged = false;
                            if (list != null) {
                                rawPresence.addAll(list);
                                for (CloudModels.LiveChatPresence p : list) {
                                    if (p == null) continue;
                                    String uid = !safeStr(p.userId).trim().isEmpty() ? p.userId.trim() : safeStr(p.id).trim();
                                    if (!uid.isEmpty()) {
                                        if (p.displayName != null && !p.displayName.trim().isEmpty()) {
                                            userNameMap.put(uid, p.displayName.trim());
                                        }
                                        if (p.photoUrl != null && p.photoUrl.trim().startsWith("https://")) {
                                            String prev = userPhotoMap.put(uid, p.photoUrl.trim());
                                            if (!p.photoUrl.trim().equals(prev)) photoChanged = true;
                                        }
                                    }
                                }
                            }
                            updateHeaderParticipants();
                            if (photoChanged && !rawMessages.isEmpty()) {
                                refreshChatListDisplay();
                            }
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

    private void attachReadReceiptsListener() {
        detachReadReceiptsListener();
        readReceiptsRegistration = firestore.observeLiveChatReadReceipts(
                new FirestoreRepository.Callback<List<CloudModels.LiveChatReadReceipt>>() {
                    @Override
                    public void onSuccess(List<CloudModels.LiveChatReadReceipt> list) {
                        if (isFinishing() || isDestroyed()) return;
                        rawReadReceipts.clear();
                        if (list != null) {
                            rawReadReceipts.addAll(list);
                            for (CloudModels.LiveChatReadReceipt r : list) {
                                if (r == null) continue;
                                String uid = !safeStr(r.userId).trim().isEmpty() ? r.userId.trim() : safeStr(r.id).trim();
                                if (!uid.isEmpty()) {
                                    if (r.displayName != null && !r.displayName.trim().isEmpty()) {
                                        userNameMap.put(uid, r.displayName.trim());
                                    }
                                    if (r.photoUrl != null && r.photoUrl.trim().startsWith("https://")) {
                                        userPhotoMap.put(uid, r.photoUrl.trim());
                                    }
                                }
                            }
                        }
                        if (!rawMessages.isEmpty()) {
                            refreshChatListDisplay();
                        }
                    }

                    @Override
                    public void onError(String message) {
                        // Non-blocking: read receipts are supplementary
                    }
                });
    }

    private void detachReadReceiptsListener() {
        if (readReceiptsRegistration != null) {
            readReceiptsRegistration.remove();
            readReceiptsRegistration = null;
        }
    }

    private void markLatestMessageAsSeenIfNeeded() {
        if (!isScreenActive || firestore == null || !firestore.isSignedIn() || rawMessages.isEmpty()) return;
        CloudModels.LiveChatMessage latest = null;
        for (int i = rawMessages.size() - 1; i >= 0; i--) {
            CloudModels.LiveChatMessage m = rawMessages.get(i);
            if (m != null && m.id != null && !m.id.trim().isEmpty()) {
                latest = m;
                break;
            }
        }
        if (latest == null) return;
        if (latest.id.equals(lastMarkedSeenMsgId)) return;
        lastMarkedSeenMsgId = latest.id;
        long msgMillis = latest.createdAt != null ? latest.createdAt.toDate().getTime() : System.currentTimeMillis();
        firestore.updateLiveChatReadReceipt(latest.id, msgMillis);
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
                            for (CloudModels.LiveChatMessage m : list) {
                                if (m == null) continue;
                                String uid = safeStr(m.userId).trim();
                                if (!uid.isEmpty()) {
                                    if (m.senderName != null && !m.senderName.trim().isEmpty()) {
                                        userNameMap.put(uid, m.senderName.trim());
                                    }
                                    if (m.senderPhotoUrl != null && m.senderPhotoUrl.trim().startsWith("https://")) {
                                        userPhotoMap.put(uid, m.senderPhotoUrl.trim());
                                    }
                                }
                            }
                        }

                        List<ChatRow> displayRows = buildDisplayRows(rawMessages);
                        adapter.submitRows(displayRows);
                        binding.layoutEmptyState.setVisibility(rawMessages.isEmpty() ? View.VISIBLE : View.GONE);
                        updateHeaderParticipants();
                        markLatestMessageAsSeenIfNeeded();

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

    private void refreshChatListDisplay() {
        if (binding == null || adapter == null) return;
        adapter.submitRows(buildDisplayRows(rawMessages));
    }

    private void detachChatListener() {
        if (chatRegistration != null) {
            chatRegistration.remove();
            chatRegistration = null;
        }
    }

    private Map<String, List<CloudModels.LiveChatReadReceipt>> buildSeenByMessageMap(
            @NonNull List<CloudModels.LiveChatMessage> source) {
        Map<String, List<CloudModels.LiveChatReadReceipt>> seenMap = new HashMap<>();
        if (source.isEmpty() || rawReadReceipts.isEmpty()) return seenMap;

        Map<String, Integer> idToIndex = new HashMap<>();
        long[] msgTimes = new long[source.size()];
        for (int i = 0; i < source.size(); i++) {
            CloudModels.LiveChatMessage m = source.get(i);
            if (m != null) {
                if (m.id != null && !m.id.isEmpty()) {
                    idToIndex.put(m.id, i);
                }
                msgTimes[i] = m.createdAt != null ? m.createdAt.toDate().getTime() : 0L;
            }
        }

        for (CloudModels.LiveChatReadReceipt r : rawReadReceipts) {
            if (r == null) continue;
            String readerUid = !safeStr(r.userId).trim().isEmpty() ? r.userId.trim() : safeStr(r.id).trim();
            if (readerUid.isEmpty() || readerUid.equals(currentUserId)) continue;

            int targetIdx = -1;
            if (r.lastSeenMessageId != null && idToIndex.containsKey(r.lastSeenMessageId)) {
                Integer exact = idToIndex.get(r.lastSeenMessageId);
                if (exact != null) targetIdx = exact;
            } else if (r.lastSeenMessageMillis > 0L) {
                for (int i = source.size() - 1; i >= 0; i--) {
                    if (msgTimes[i] > 0L && msgTimes[i] <= r.lastSeenMessageMillis) {
                        targetIdx = i;
                        break;
                    }
                }
            }
            if (targetIdx < 0 || targetIdx >= source.size()) continue;
            CloudModels.LiveChatMessage targetMsg = source.get(targetIdx);
            if (targetMsg == null || targetMsg.id == null || targetMsg.id.isEmpty()) continue;
            // Don't show the message's own sender as a "seen" avatar underneath their own message
            if (readerUid.equals(safeStr(targetMsg.userId).trim())) continue;

            List<CloudModels.LiveChatReadReceipt> bucket = seenMap.get(targetMsg.id);
            if (bucket == null) {
                bucket = new ArrayList<>();
                seenMap.put(targetMsg.id, bucket);
            }
            bucket.add(r);
        }
        return seenMap;
    }

    private List<ChatRow> buildDisplayRows(@NonNull List<CloudModels.LiveChatMessage> source) {
        List<ChatRow> rows = new ArrayList<>();
        if (source.isEmpty()) return rows;

        Map<String, List<CloudModels.LiveChatReadReceipt>> seenByMap = buildSeenByMessageMap(source);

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

            String resolvedPhoto = safeStr(msg.senderPhotoUrl).trim();
            if (resolvedPhoto.isEmpty() && !safeStr(msg.userId).trim().isEmpty()) {
                resolvedPhoto = safeStr(userPhotoMap.get(msg.userId.trim())).trim();
            }
            List<CloudModels.LiveChatReadReceipt> seenList =
                    (msg.id != null && seenByMap.containsKey(msg.id)) ? seenByMap.get(msg.id) : null;

            rows.add(ChatRow.message(msg, grouped, resolvedPhoto, seenList));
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

        FrameLayout[] frames = {binding.frameStackAvatar1, binding.frameStackAvatar2, binding.frameStackAvatar3};
        TextView[] slots = {binding.tvStackAvatar1, binding.tvStackAvatar2, binding.tvStackAvatar3};
        ImageView[] imgs = {binding.imgStackAvatar1, binding.imgStackAvatar2, binding.imgStackAvatar3};
        if (onlineUsers.isEmpty()) {
            binding.layoutAvatarStack.setVisibility(View.GONE);
            for (FrameLayout f : frames) {
                f.setVisibility(View.GONE);
            }
            return;
        }

        binding.layoutAvatarStack.setVisibility(View.VISIBLE);
        int slotIdx = 0;
        for (Map.Entry<String, String> entry : onlineUsers.entrySet()) {
            if (slotIdx >= frames.length) break;
            String uid = entry.getKey();
            int colorIdx = Math.abs(uid.hashCode()) % AVATAR_BG_COLORS.length;
            frames[slotIdx].setBackground(createRingAvatarDrawable(AVATAR_BG_COLORS[colorIdx], headerBg, ringStrokePx));
            slots[slotIdx].setText(extractInitials(entry.getValue()));
            slots[slotIdx].setTextColor(AVATAR_TEXT_COLORS[colorIdx]);
            slots[slotIdx].setBackground(null);
            frames[slotIdx].setVisibility(View.VISIBLE);
            loadCircularAvatar(this, imgs[slotIdx], slots[slotIdx], userPhotoMap.get(uid));
            slotIdx++;
        }
        for (int i = slotIdx; i < frames.length; i++) {
            frames[i].setVisibility(View.GONE);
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

    private void onReactionPillClicked(@NonNull CloudModels.LiveChatMessage msg, @NonNull String reactionKey) {
        if (!firestore.isSignedIn() || msg.id == null || msg.id.trim().isEmpty()) {
            Toast.makeText(this, R.string.live_chat_signin_required, Toast.LENGTH_SHORT).show();
            return;
        }
        String myReaction = (msg.reactions != null && !currentUserId.isEmpty())
                ? msg.reactions.get(currentUserId) : null;
        firestore.toggleLiveChatReaction(msg.id, reactionKey, myReaction, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                // Live snapshot updates pills automatically
            }

            @Override
            public void onError(String message) {
                if (!isFinishing() && !isDestroyed()) {
                    Toast.makeText(LiveWeatherChatActivity.this, message, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void showSeenByDialog(@NonNull List<CloudModels.LiveChatReadReceipt> readers) {
        if (readers.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < readers.size(); i++) {
            CloudModels.LiveChatReadReceipt r = readers.get(i);
            String name = (r.displayName != null && !r.displayName.trim().isEmpty())
                    ? r.displayName.trim() : "Kaktarua Member";
            if (i > 0) sb.append('\n');
            sb.append("✓  ").append(name);
        }
        String countStr = isBn ? toBanglaDigits(String.valueOf(readers.size())) : String.valueOf(readers.size());
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.live_chat_seen_by_title) + " (" + countStr + ")")
                .setMessage(sb.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void showReactionsDetailDialog(@NonNull CloudModels.LiveChatMessage msg) {
        if (msg.reactions == null || msg.reactions.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = 0; i < REACTION_KEYS.length; i++) {
            String key = REACTION_KEYS[i];
            String emoji = REACTION_EMOJIS[i];
            String label = getString(REACTION_LABEL_RES[i]);
            for (Map.Entry<String, String> entry : msg.reactions.entrySet()) {
                if (key.equals(entry.getValue())) {
                    String name = userNameMap.get(entry.getKey());
                    if (name == null || name.trim().isEmpty()) {
                        name = entry.getKey().equals(currentUserId) ? (isBn ? "আপনি" : "You") : "Kaktarua Member";
                    }
                    if (count > 0) sb.append('\n');
                    sb.append(emoji).append("  ").append(name).append(" (").append(label).append(")");
                    count++;
                }
            }
        }
        if (count == 0) return;
        String countStr = isBn ? toBanglaDigits(String.valueOf(count)) : String.valueOf(count);
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.live_chat_reactions_title) + " (" + countStr + ")")
                .setMessage(sb.toString())
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void onMessageLongPressed(@NonNull CloudModels.LiveChatMessage msg) {
        boolean isMine = !currentUserId.isEmpty() && currentUserId.equals(msg.userId);
        boolean isAdmin = "SUPER_ADMIN".equals(currentUserRole) || "ADMIN".equals(currentUserRole);
        boolean hasText = msg.text != null && !msg.text.trim().isEmpty();
        boolean hasReactions = msg.reactions != null && !msg.reactions.isEmpty();
        boolean canReact = firestore.isSignedIn() && msg.id != null && !msg.id.isEmpty();
        boolean canDelete = (isMine || isAdmin) && msg.id != null && !msg.id.isEmpty();
        boolean canReport = firestore.isSignedIn() && msg.id != null && !msg.id.isEmpty();

        if (!canReact && !hasText && !canReport && !canDelete) return;

        float d = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Math.round(16 * d), Math.round(16 * d), Math.round(16 * d), Math.round(10 * d));

        final AlertDialog[] dialogHolder = new AlertDialog[1];

        if (canReact) {
            TextView tvPrompt = new TextView(this);
            tvPrompt.setText(R.string.live_chat_react_prompt);
            tvPrompt.setTextSize(12.5f);
            tvPrompt.setTextColor(ContextCompat.getColor(this, R.color.md_on_surface_variant));
            tvPrompt.setPadding(Math.round(4 * d), 0, Math.round(4 * d), Math.round(8 * d));
            root.addView(tvPrompt);

            HorizontalScrollView hsv = new HorizontalScrollView(this);
            hsv.setHorizontalScrollBarEnabled(false);
            LinearLayout emojiRow = new LinearLayout(this);
            emojiRow.setOrientation(LinearLayout.HORIZONTAL);
            emojiRow.setGravity(Gravity.CENTER_VERTICAL);

            GradientDrawable barBg = new GradientDrawable();
            barBg.setColor(ContextCompat.getColor(this, R.color.chat_canvas_bg));
            barBg.setCornerRadius(24 * d);
            barBg.setStroke(Math.round(1 * d), Color.parseColor("#E2E8F0"));
            emojiRow.setBackground(barBg);
            emojiRow.setPadding(Math.round(6 * d), Math.round(6 * d), Math.round(6 * d), Math.round(6 * d));

            String myCurrentReaction = (msg.reactions != null && !currentUserId.isEmpty())
                    ? msg.reactions.get(currentUserId) : null;

            for (int i = 0; i < REACTION_KEYS.length; i++) {
                final String reactionKey = REACTION_KEYS[i];
                final String emoji = REACTION_EMOJIS[i];
                final String label = getString(REACTION_LABEL_RES[i]);
                boolean selected = reactionKey.equals(myCurrentReaction);

                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setMinimumWidth(Math.round(48 * d));
                cell.setMinimumHeight(Math.round(52 * d));
                cell.setPadding(Math.round(7 * d), Math.round(5 * d), Math.round(7 * d), Math.round(5 * d));
                cell.setContentDescription(label);
                cell.setClickable(true);
                cell.setFocusable(true);

                if (selected) {
                    GradientDrawable selBg = new GradientDrawable();
                    selBg.setColor(Color.parseColor("#DCFCE7"));
                    selBg.setStroke(Math.round(1.5f * d), ContextCompat.getColor(this, R.color.agri_green));
                    selBg.setCornerRadius(16 * d);
                    cell.setBackground(selBg);
                }

                TextView tvEmoji = new TextView(this);
                tvEmoji.setText(emoji);
                tvEmoji.setTextSize(22f);
                tvEmoji.setGravity(Gravity.CENTER);
                cell.addView(tvEmoji);

                TextView tvLabel = new TextView(this);
                tvLabel.setText(label);
                tvLabel.setTextSize(10f);
                tvLabel.setTextColor(selected
                        ? ContextCompat.getColor(this, R.color.agri_green)
                        : ContextCompat.getColor(this, R.color.md_on_surface_variant));
                tvLabel.setGravity(Gravity.CENTER);
                cell.addView(tvLabel);

                cell.setOnClickListener(v -> {
                    if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                    onReactionPillClicked(msg, reactionKey);
                });

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMarginEnd(Math.round(3 * d));
                emojiRow.addView(cell, lp);
            }

            hsv.addView(emojiRow);
            root.addView(hsv);
        }

        View divider = new View(this);
        divider.setBackgroundColor(Color.parseColor("#E2E8F0"));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1 * d)));
        divLp.topMargin = Math.round(12 * d);
        divLp.bottomMargin = Math.round(4 * d);
        root.addView(divider, divLp);

        if (hasReactions) {
            int rCount = msg.reactions.size();
            String cntStr = isBn ? toBanglaDigits(String.valueOf(rCount)) : String.valueOf(rCount);
            root.addView(createDialogActionRow(
                    getString(R.string.live_chat_reactions_title) + " (" + cntStr + ")",
                    ContextCompat.getColor(this, R.color.md_on_surface),
                    () -> {
                        if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                        showReactionsDetailDialog(msg);
                    }
            ));
        }
        if (hasText) {
            root.addView(createDialogActionRow(
                    getString(R.string.live_chat_copy_btn),
                    ContextCompat.getColor(this, R.color.md_on_surface),
                    () -> {
                        if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                        copyMessageText(msg.text);
                    }
            ));
        }
        if (canReport) {
            root.addView(createDialogActionRow(
                    getString(R.string.live_chat_report_btn),
                    ContextCompat.getColor(this, R.color.md_on_surface),
                    () -> {
                        if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                        showReportToAdminDialog(msg);
                    }
            ));
        }
        if (canDelete) {
            root.addView(createDialogActionRow(
                    getString(R.string.live_chat_delete_btn),
                    Color.parseColor("#DC2626"),
                    () -> {
                        if (dialogHolder[0] != null) dialogHolder[0].dismiss();
                        confirmDeleteMessage(msg);
                    }
            ));
        }

        AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setView(root)
                .create();
        dialogHolder[0] = dlg;
        dlg.show();
    }

    private TextView createDialogActionRow(@NonNull String title, int textColor, @NonNull Runnable onClick) {
        float d = getResources().getDisplayMetrics().density;
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(15f);
        tv.setTextColor(textColor);
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setMinimumHeight(Math.round(48 * d));
        tv.setPadding(Math.round(8 * d), Math.round(10 * d), Math.round(8 * d), Math.round(10 * d));
        tv.setClickable(true);
        tv.setFocusable(true);
        android.util.TypedValue outValue = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            tv.setBackgroundResource(outValue.resourceId);
        }
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }

    private static void loadCircularAvatar(@NonNull Context ctx, @NonNull ImageView imgView,
                                           @NonNull TextView fallbackInitials, @Nullable String photoUrl) {
        if (ctx instanceof android.app.Activity) {
            android.app.Activity act = (android.app.Activity) ctx;
            if (act.isFinishing() || act.isDestroyed()) return;
        }
        String cleanUrl = photoUrl != null ? photoUrl.trim() : "";
        if (cleanUrl.startsWith("https://")) {
            fallbackInitials.setVisibility(View.VISIBLE);
            imgView.setVisibility(View.VISIBLE);
            try {
                Glide.with(ctx)
                        .load(cleanUrl)
                        .circleCrop()
                        .listener(new RequestListener<Drawable>() {
                            @Override
                            public boolean onLoadFailed(@Nullable GlideException e, Object model,
                                                        @NonNull Target<Drawable> target, boolean isFirstResource) {
                                imgView.setVisibility(View.GONE);
                                fallbackInitials.setVisibility(View.VISIBLE);
                                return false;
                            }

                            @Override
                            public boolean onResourceReady(@NonNull Drawable resource, @NonNull Object model,
                                                           Target<Drawable> target, @NonNull DataSource dataSource,
                                                           boolean isFirstResource) {
                                fallbackInitials.setVisibility(View.INVISIBLE);
                                imgView.setVisibility(View.VISIBLE);
                                return false;
                            }
                        })
                        .into(imgView);
            } catch (Exception ignored) {
                imgView.setVisibility(View.GONE);
                fallbackInitials.setVisibility(View.VISIBLE);
            }
        } else {
            try {
                Glide.with(ctx).clear(imgView);
            } catch (Exception ignored) {
            }
            imgView.setImageDrawable(null);
            imgView.setVisibility(View.GONE);
            fallbackInitials.setVisibility(View.VISIBLE);
        }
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
        final String resolvedPhotoUrl;
        final Map<String, String> reactionsSnapshot;
        final List<CloudModels.LiveChatReadReceipt> seenBy;
        final String seenBySignature;

        private ChatRow(int type, String stableId, String dateLabel,
                        CloudModels.LiveChatMessage message, boolean groupedWithPrev,
                        String resolvedPhotoUrl,
                        @Nullable List<CloudModels.LiveChatReadReceipt> seenBy) {
            this.type = type;
            this.stableId = stableId;
            this.dateLabel = dateLabel;
            this.message = message;
            this.groupedWithPrev = groupedWithPrev;
            this.resolvedPhotoUrl = resolvedPhotoUrl != null ? resolvedPhotoUrl : "";
            this.reactionsSnapshot = (message != null && message.reactions != null)
                    ? new HashMap<>(message.reactions) : new HashMap<>();
            this.seenBy = seenBy != null ? new ArrayList<>(seenBy) : new ArrayList<>();
            StringBuilder sig = new StringBuilder();
            for (CloudModels.LiveChatReadReceipt r : this.seenBy) {
                sig.append(safeStr(r.userId)).append('|').append(safeStr(r.photoUrl)).append(';');
            }
            this.seenBySignature = sig.toString();
        }

        static ChatRow dateHeader(String dayKey, String label) {
            return new ChatRow(TYPE_DATE_HEADER, "date_" + dayKey, label, null, false, "", null);
        }

        static ChatRow message(CloudModels.LiveChatMessage msg, boolean groupedWithPrev,
                               String resolvedPhotoUrl,
                               @Nullable List<CloudModels.LiveChatReadReceipt> seenBy) {
            String key = (msg.id != null && !msg.id.isEmpty())
                    ? msg.id
                    : (safeStr(msg.userId) + "_" + (msg.createdAt != null ? msg.createdAt.toDate().getTime() : 0L));
            return new ChatRow(TYPE_MESSAGE, "msg_" + key, null, msg, groupedWithPrev, resolvedPhotoUrl, seenBy);
        }
    }

    private interface LongPressListener {
        void onLongPress(@NonNull CloudModels.LiveChatMessage msg);
    }

    private interface PhotoClickListener {
        void onPhotoClick(@NonNull Bitmap bitmap, @Nullable String caption);
    }

    private interface ReactionClickListener {
        void onReactionClick(@NonNull CloudModels.LiveChatMessage msg, @NonNull String reactionKey);
    }

    private interface SeenByClickListener {
        void onSeenByClick(@NonNull List<CloudModels.LiveChatReadReceipt> readers);
    }

    private static final class LiveChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final List<ChatRow> rows = new ArrayList<>();
        private final boolean isBn;
        private final LongPressListener longPressListener;
        private final PhotoClickListener photoClickListener;
        private final ReactionClickListener reactionClickListener;
        private final SeenByClickListener seenByClickListener;
        private final SimpleDateFormat timeFmt = new SimpleDateFormat("h:mm a", Locale.US);
        private final LruCache<String, Bitmap> bitmapCache = new LruCache<>(24);
        private String currentUserId = "";
        private boolean canModerate = false;

        LiveChatAdapter(boolean isBn,
                        LongPressListener longPressListener,
                        PhotoClickListener photoClickListener,
                        ReactionClickListener reactionClickListener,
                        SeenByClickListener seenByClickListener) {
            this.isBn = isBn;
            this.longPressListener = longPressListener;
            this.photoClickListener = photoClickListener;
            this.reactionClickListener = reactionClickListener;
            this.seenByClickListener = seenByClickListener;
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
                            && Objects.equals(a.message.locationName, b.message.locationName)
                            && Objects.equals(a.resolvedPhotoUrl, b.resolvedPhotoUrl)
                            && Objects.equals(a.reactionsSnapshot, b.reactionsSnapshot)
                            && Objects.equals(a.seenBySignature, b.seenBySignature);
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

        private void bindReactions(@NonNull LinearLayout container,
                                   @NonNull CloudModels.LiveChatMessage m,
                                   @NonNull Map<String, String> reactionsMap,
                                   float density) {
            container.removeAllViews();
            if (reactionsMap.isEmpty()) {
                container.setVisibility(View.GONE);
                return;
            }
            Context ctx = container.getContext();
            String myReaction = !currentUserId.isEmpty() ? reactionsMap.get(currentUserId) : null;
            int added = 0;

            for (int i = 0; i < REACTION_KEYS.length; i++) {
                final String key = REACTION_KEYS[i];
                int count = 0;
                for (String val : reactionsMap.values()) {
                    if (key.equals(val)) count++;
                }
                if (count <= 0) continue;

                boolean mine = key.equals(myReaction);
                String countText = count > 1
                        ? (" " + (isBn ? toBanglaDigits(String.valueOf(count)) : count))
                        : "";
                TextView pill = new TextView(ctx);
                pill.setText(REACTION_EMOJIS[i] + countText);
                pill.setTextSize(11.5f);
                pill.setIncludeFontPadding(false);
                pill.setGravity(Gravity.CENTER);
                pill.setPadding(
                        Math.round(7 * density), Math.round(3 * density),
                        Math.round(7 * density), Math.round(3 * density));
                pill.setTextColor(mine
                        ? ContextCompat.getColor(ctx, R.color.agri_green)
                        : ContextCompat.getColor(ctx, R.color.md_on_surface));
                pill.setContentDescription(ctx.getString(REACTION_LABEL_RES[i]));

                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(14 * density);
                if (mine) {
                    bg.setColor(Color.parseColor("#DCFCE7"));
                    bg.setStroke(Math.round(1.2f * density), ContextCompat.getColor(ctx, R.color.agri_green));
                } else {
                    bg.setColor(Color.WHITE);
                    bg.setStroke(Math.round(1f * density), Color.parseColor("#E2E8F0"));
                }
                pill.setBackground(bg);
                pill.setOnClickListener(v -> reactionClickListener.onReactionClick(m, key));
                pill.setOnLongClickListener(v -> {
                    longPressListener.onLongPress(m);
                    return true;
                });

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (added > 0) lp.setMarginStart(Math.round(4 * density));
                container.addView(pill, lp);
                added++;
            }
            container.setVisibility(added > 0 ? View.VISIBLE : View.GONE);
        }

        private void bindSeenBy(@NonNull LinearLayout container,
                                @NonNull List<CloudModels.LiveChatReadReceipt> readers,
                                float density) {
            container.removeAllViews();
            if (readers.isEmpty()) {
                container.setVisibility(View.GONE);
                container.setOnClickListener(null);
                return;
            }
            Context ctx = container.getContext();
            int maxShown = 5;
            int avatarSizePx = Math.round(17 * density);
            int ringPx = Math.max(1, Math.round(1.2f * density));
            int canvasBg = ContextCompat.getColor(ctx, R.color.chat_canvas_bg);

            int showCount = Math.min(maxShown, readers.size());
            for (int i = 0; i < showCount; i++) {
                CloudModels.LiveChatReadReceipt r = readers.get(i);
                String uid = !safeStr(r.userId).trim().isEmpty() ? r.userId.trim() : safeStr(r.id).trim();
                String name = !safeStr(r.displayName).trim().isEmpty() ? r.displayName.trim() : "Member";
                int colorIdx = Math.abs(uid.hashCode()) % AVATAR_BG_COLORS.length;

                FrameLayout slot = new FrameLayout(ctx);
                slot.setBackground(createRingAvatarDrawable(AVATAR_BG_COLORS[colorIdx], canvasBg, ringPx));

                TextView tvInit = new TextView(ctx);
                tvInit.setText(extractInitials(name));
                tvInit.setTextSize(7f);
                tvInit.setTextColor(AVATAR_TEXT_COLORS[colorIdx]);
                tvInit.setGravity(Gravity.CENTER);
                tvInit.setIncludeFontPadding(false);
                slot.addView(tvInit, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                ImageView img = new ImageView(ctx);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setPadding(ringPx, ringPx, ringPx, ringPx);
                slot.addView(img, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                loadCircularAvatar(ctx, img, tvInit, r.photoUrl);

                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(avatarSizePx, avatarSizePx);
                if (i > 0) lp.setMarginStart(Math.round(-3 * density));
                container.addView(slot, lp);
            }

            if (readers.size() > maxShown) {
                int extra = readers.size() - maxShown;
                String extraLabel = "+" + (isBn ? toBanglaDigits(String.valueOf(extra)) : extra);
                TextView tvExtra = new TextView(ctx);
                tvExtra.setText(extraLabel);
                tvExtra.setTextSize(9.5f);
                tvExtra.setTextColor(ContextCompat.getColor(ctx, R.color.md_on_surface_variant));
                tvExtra.setIncludeFontPadding(false);
                tvExtra.setPadding(Math.round(4 * density), 0, Math.round(2 * density), 0);
                container.addView(tvExtra);
            }

            container.setVisibility(View.VISIBLE);
            container.setOnClickListener(v -> seenByClickListener.onSeenByClick(readers));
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
                bindReactions(h.layoutMineReactions, m, row.reactionsSnapshot, density);
                h.layoutOtherReactions.setVisibility(View.GONE);
            } else {
                h.layoutMine.setVisibility(View.GONE);
                h.layoutOther.setVisibility(View.VISIBLE);
                h.tvOtherText.setText(m.text != null ? m.text : "");
                bindPhotoSection(h.cardOtherPhoto, h.imgOtherPhoto, h.tvOtherText, m, density);

                String displayName = (m.senderName != null && !m.senderName.trim().isEmpty())
                        ? m.senderName.trim() : "Member";

                if (row.groupedWithPrev) {
                    h.tvOtherAvatar.setVisibility(View.INVISIBLE);
                    Glide.with(ctx).clear(h.imgOtherAvatar);
                    h.imgOtherAvatar.setVisibility(View.GONE);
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
                    loadCircularAvatar(ctx, h.imgOtherAvatar, h.tvOtherAvatar, row.resolvedPhotoUrl);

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
                bindReactions(h.layoutOtherReactions, m, row.reactionsSnapshot, density);
                h.layoutMineReactions.setVisibility(View.GONE);
            }

            bindSeenBy(h.layoutSeenBy, row.seenBy, density);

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
            final ImageView imgOtherAvatar, imgOtherPhoto, imgMinePhoto;
            final TextView tvOtherAvatar, tvOtherName, tvOtherRoleBadge, tvOtherTime, tvOtherLocation, tvOtherText;
            final TextView tvMineRoleBadge, tvMineTime, tvMineText;
            final LinearLayout layoutOtherReactions, layoutMineReactions, layoutSeenBy;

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
                imgOtherAvatar = itemView.findViewById(R.id.img_other_avatar);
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
                layoutOtherReactions = itemView.findViewById(R.id.layout_other_reactions);
                layoutMineReactions = itemView.findViewById(R.id.layout_mine_reactions);
                layoutSeenBy = itemView.findViewById(R.id.layout_seen_by);
            }
        }
    }
}
