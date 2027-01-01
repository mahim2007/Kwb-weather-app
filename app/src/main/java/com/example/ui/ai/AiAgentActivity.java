package com.example.ui.ai;

import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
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
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.ai.AiChatHistoryRepository;
import com.example.data.ai.AiQuotaManager;
import com.example.data.ai.AppCheckHelper;
import com.example.data.ai.KaktaruaAiClient;
import com.example.data.firebase.GoogleAuthHelper;
import com.example.data.model.BangladeshDirectory;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAiAgentBinding;
import com.example.domain.MarkdownFormatter;
import com.example.domain.WeatherFormatter;
import com.example.util.WeatherVoiceHelper;
import com.google.android.material.button.MaterialButton;
import com.google.firebase.auth.FirebaseUser;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal, Modern Kaktarua AI Agent Screen:
 * - Grounded in real-time Open-Meteo weather data for the active location + any asked district
 * - Multi-turn streaming bilingual (Bangla & English) conversation with 1-tap copy
 * - Sky Scan multimodal vision using zero-permission Android Photo Picker
 * - Cloud Firestore account-bound daily quota (20/day per Google account, resistant to Clear Data)
 */
public class AiAgentActivity extends AppCompatActivity {

    public static final String EXTRA_INITIAL_PROMPT = "initial_prompt";

    private ActivityAiAgentBinding binding;
    private PreferencesManager prefs;
    private WeatherRepository repository;
    private AiChatHistoryRepository historyRepo;
    private WeatherSnapshot activeSnapshot;
    private Bitmap pendingSkyBitmap;
    private boolean requestInFlight = false;
    private boolean authInProgress = false;
    private long activeSessionId = -1L;

    private final List<ChatUiMessage> messages = new ArrayList<>();
    private ChatAdapter chatAdapter;
    private WeatherVoiceHelper voiceHelper;
    private int speakingPosition = RecyclerView.NO_POSITION;
    private final ExecutorService imageDecodeExecutor = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<PickVisualMediaRequest> skyPhotoPicker =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null) {
                    loadBitmapFromUri(uri);
                }
            });

    private final ActivityResultLauncher<Intent> voiceInputLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    ArrayList<String> matches = result.getData()
                            .getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                    if (matches != null && !matches.isEmpty()) {
                        String spoken = matches.get(0);
                        if (spoken != null && !spoken.trim().isEmpty()) {
                            binding.etPrompt.setText(spoken.trim());
                            binding.etPrompt.setSelection(binding.etPrompt.length());
                            submitTypedPrompt();
                        }
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppCheckHelper.ensureInitialized(this);
        com.example.data.ai.CloudflareProxyAiClient.warmUpAsync();
        EdgeToEdge.enable(this);
        binding = ActivityAiAgentBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        prefs = new PreferencesManager(this);
        repository = WeatherRepository.getInstance(this);
        historyRepo = new AiChatHistoryRepository(this);

        if (repository.getFirestore().isSignedIn()) {
            repository.getFirestore().fetchUserRole(new com.example.data.firebase.FirestoreRepository.Callback<String>() {
                @Override
                public void onSuccess(String role) {
                    if (isFinishing() || isDestroyed()) return;
                    if (!com.example.ui.common.RolePermissionManager.hasPermission(
                            AiAgentActivity.this, role,
                            com.example.ui.common.RolePermissionManager.PERM_USE_AI_ASSISTANT)) {
                        Toast.makeText(AiAgentActivity.this, R.string.perm_denied_feature, Toast.LENGTH_LONG).show();
                        finish();
                    }
                }
                @Override public void onError(String message) {}
            });
        } else if (!com.example.ui.common.RolePermissionManager.hasPermission(
                this, com.example.ui.common.RolePermissionManager.ROLE_USER,
                com.example.ui.common.RolePermissionManager.PERM_USE_AI_ASSISTANT)) {
            Toast.makeText(this, R.string.perm_denied_feature, Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        voiceHelper = new WeatherVoiceHelper(this);
        voiceHelper.setListener(new WeatherVoiceHelper.VoiceStateListener() {
            @Override
            public void onSpeakingChanged(boolean speaking) {
                if (isFinishing() || isDestroyed()) return;
                if (!speaking && speakingPosition != RecyclerView.NO_POSITION) {
                    int prev = speakingPosition;
                    speakingPosition = RecyclerView.NO_POSITION;
                    chatAdapter.setSpeakingPosition(RecyclerView.NO_POSITION);
                    if (prev >= 0 && prev < messages.size()) {
                        chatAdapter.notifyItemChanged(prev);
                    }
                }
            }

            @Override
            public void onError(@NonNull String message) {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(AiAgentActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });

        setupHeaderActions();

        chatAdapter = new ChatAdapter(messages, this::retryLastPrompt, this::copyReplyToClipboard, this::toggleSpeakReply);
        LinearLayoutManager lm = new LinearLayoutManager(this);
        lm.setStackFromEnd(false);
        binding.rvChat.setLayoutManager(lm);
        binding.rvChat.setAdapter(chatAdapter);

        // Always start cleanly with a fresh New Chat (Gemini / ChatGPT style);
        // past conversations remain saved and can be resumed anytime from Chat History.
        startNewChat(false);

        setupInputs();
        refreshQuotaUi();
        syncCloudQuota(false);
        syncCloudChatHistory();
        loadActiveWeatherContext();
    }

    private void setupHeaderActions() {
        binding.btnBack.setOnClickListener(v -> finish());
        binding.btnNewChat.setOnClickListener(v -> startNewChat(true));
        binding.btnChatHistory.setOnClickListener(v -> openChatHistorySheet());

        binding.layoutQuotaPill.setOnClickListener(v -> {
            if (!AiQuotaManager.isSignedIn()) {
                triggerGoogleSignIn(false);
            } else {
                syncCloudQuota(true);
            }
        });

        binding.btnAiGoogleSignin.setOnClickListener(v -> triggerGoogleSignIn(false));
        binding.btnSwitchAccount.setOnClickListener(v -> triggerGoogleSignIn(true));
    }

    private void syncCloudQuota(boolean showToast) {
        AiQuotaManager.syncFromCloud(this, (signedIn, remaining) -> {
            if (isFinishing() || isDestroyed()) return;
            refreshQuotaUi();
            if (showToast && signedIn) {
                String badge = AiQuotaManager.formatCompactQuotaBadge(this, prefs.isBengali());
                Toast.makeText(this, getString(R.string.ai_quota_synced_toast, badge), Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void triggerGoogleSignIn(boolean switchAccount) {
        if (authInProgress) return;
        authInProgress = true;
        binding.btnAiGoogleSignin.setEnabled(false);
        binding.btnSwitchAccount.setEnabled(false);

        Runnable launchPicker = () -> GoogleAuthHelper.signInInteractive(this, new GoogleAuthHelper.AuthCallback() {
            @Override
            public void onSuccess(FirebaseUser user) {
                if (isFinishing() || isDestroyed()) return;
                authInProgress = false;
                binding.btnAiGoogleSignin.setEnabled(true);
                binding.btnSwitchAccount.setEnabled(true);
                refreshQuotaUi();
                syncCloudQuota(true);
                syncCloudChatHistory();
            }

            @Override
            public void onCancelled() {
                if (isFinishing() || isDestroyed()) return;
                authInProgress = false;
                binding.btnAiGoogleSignin.setEnabled(true);
                binding.btnSwitchAccount.setEnabled(true);
                refreshQuotaUi();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                authInProgress = false;
                binding.btnAiGoogleSignin.setEnabled(true);
                binding.btnSwitchAccount.setEnabled(true);
                refreshQuotaUi();
                Toast.makeText(AiAgentActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });

        if (switchAccount && AiQuotaManager.isSignedIn()) {
            GoogleAuthHelper.signOut(this, () -> {
                if (isFinishing() || isDestroyed()) return;
                refreshQuotaUi();
                launchPicker.run();
            });
        } else {
            launchPicker.run();
        }
    }

    private void syncCloudChatHistory() {
        historyRepo.syncFromCloudAsync(changed -> {
            // Silently keeps cloud history synced in local Room DB for AiHistoryBottomSheet
            // without hijacking the user's fresh New Chat screen.
        });
    }

    private void startNewChat(boolean showToast) {
        if (requestInFlight) {
            Toast.makeText(this, R.string.ai_thinking, Toast.LENGTH_SHORT).show();
            return;
        }
        activeSessionId = -1L;
        clearPendingImage();
        resetToWelcomeHero();
        if (showToast) {
            Toast.makeText(this, R.string.ai_new_chat_started, Toast.LENGTH_SHORT).show();
        }
    }

    private void resetToWelcomeHero() {
        messages.clear();
        chatAdapter.notifyDataSetChanged();
        updateEmptyVsChatState();
    }

    private void updateEmptyVsChatState() {
        if (binding == null) return;
        boolean empty = messages.isEmpty();
        binding.layoutAiWelcomeHero.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.rvChat.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void applyLoadedSession(@NonNull AiChatHistoryRepository.LoadedSession loaded) {
        messages.clear();
        if (loaded.session != null) {
            activeSessionId = loaded.session.id;
            for (AiChatHistoryRepository.LoadedMessage lm : loaded.messages) {
                messages.add(new ChatUiMessage(lm.fromUser, lm.text, lm.image));
            }
        } else {
            activeSessionId = -1L;
        }
        chatAdapter.notifyDataSetChanged();
        updateEmptyVsChatState();
        if (!messages.isEmpty()) {
            binding.rvChat.scrollToPosition(messages.size() - 1);
        }
    }

    private void openChatHistorySheet() {
        AiHistoryBottomSheet.show(this, historyRepo, activeSessionId, prefs.isBengali(),
                new AiHistoryBottomSheet.Listener() {
                    @Override
                    public void onSessionSelected(long sessionId) {
                        if (requestInFlight) {
                            Toast.makeText(AiAgentActivity.this, R.string.ai_thinking, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        historyRepo.loadSessionById(sessionId, loaded -> {
                            if (isFinishing() || isDestroyed()) return;
                            applyLoadedSession(loaded);
                        });
                    }

                    @Override
                    public void onNewChatRequested() {
                        startNewChat(true);
                    }

                    @Override
                    public void onSessionDeleted(long sessionId) {
                        if (sessionId == activeSessionId) {
                            activeSessionId = -1L;
                            resetToWelcomeHero();
                        }
                    }

                    @Override
                    public void onAllCleared() {
                        activeSessionId = -1L;
                        resetToWelcomeHero();
                    }
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshQuotaUi();
        syncCloudQuota(false);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (voiceHelper != null) {
            voiceHelper.stop();
        }
    }

    @Override
    protected void onDestroy() {
        imageDecodeExecutor.shutdownNow();
        if (voiceHelper != null) {
            voiceHelper.shutdown();
        }
        super.onDestroy();
    }

    private void refreshQuotaUi() {
        if (binding == null) return;
        boolean isBn = prefs.isBengali();
        boolean signedIn = AiQuotaManager.isSignedIn();
        boolean low = AiQuotaManager.isLowQuota(this);
        boolean exhausted = AiQuotaManager.isQuotaExhausted(this);

        binding.tvQuotaPill.setText(AiQuotaManager.formatCompactQuotaBadge(this, isBn));
        int tintColor = ContextCompat.getColor(
                this,
                (!signedIn || low) ? R.color.offline_banner_text : R.color.md_primary
        );
        int textColor = ContextCompat.getColor(
                this,
                (!signedIn || low) ? R.color.offline_banner_text : R.color.md_on_surface
        );
        binding.imgQuotaShield.setColorFilter(tintColor);
        binding.tvQuotaPill.setTextColor(textColor);

        binding.layoutSigninGate.setVisibility(signedIn ? View.GONE : View.VISIBLE);
        binding.layoutQuotaBanner.setVisibility((signedIn && exhausted) ? View.VISIBLE : View.GONE);
        updateSendButtonState();
    }

    private void setupInputs() {
        boolean isBn = prefs.isBengali();

        binding.btnAttachSky.setOnClickListener(v -> launchSkyScanPicker());
        binding.chipSkyScan.setOnClickListener(v -> launchSkyScanPicker());
        binding.btnVoiceInput.setOnClickListener(v -> launchVoiceInput());

        binding.btnRemoveImage.setOnClickListener(v -> clearPendingImage());

        binding.chipTodayPlan.setOnClickListener(v -> fillPromptInput(getString(R.string.ai_chip_today_plan)));
        binding.chipRainFog.setOnClickListener(v -> fillPromptInput(getString(R.string.ai_chip_rain_fog)));
        binding.chipAgri.setOnClickListener(v -> fillPromptInput(getString(R.string.ai_chip_agri)));
        binding.chipTravel.setOnClickListener(v -> fillPromptInput(getString(R.string.ai_chip_travel)));
        binding.chipSafety.setOnClickListener(v -> fillPromptInput(getString(R.string.ai_chip_safety)));

        binding.btnSend.setOnClickListener(v -> submitTypedPrompt());
        binding.etPrompt.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                submitTypedPrompt();
                return true;
            }
            return false;
        });

        binding.etPrompt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateSendButtonState();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        updateSendButtonState();
    }

    private void fillPromptInput(@NonNull String promptText) {
        if (binding == null) return;
        binding.etPrompt.setText(promptText);
        binding.etPrompt.setSelection(binding.etPrompt.length());
        binding.etPrompt.requestFocus();
        updateSendButtonState();
    }

    private void updateSendButtonState() {
        if (binding == null) return;
        String text = binding.etPrompt.getText() != null ? binding.etPrompt.getText().toString().trim() : "";
        boolean hasInput = !text.isEmpty() || pendingSkyBitmap != null;
        boolean ready = !requestInFlight && hasInput;
        binding.btnSend.setEnabled(!requestInFlight);
        binding.btnSend.setAlpha(ready ? 1f : 0.45f);
    }

    private void launchSkyScanPicker() {
        skyPhotoPicker.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build());
    }

    private void launchVoiceInput() {
        if (requestInFlight) {
            Toast.makeText(this, R.string.ai_thinking, Toast.LENGTH_SHORT).show();
            return;
        }
        if (voiceHelper != null) {
            voiceHelper.stop();
        }
        boolean isBn = prefs.isBengali();
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, isBn ? "bn-BD" : "en-US");
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.ai_voice_prompt));
        try {
            voiceInputLauncher.launch(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.ai_voice_not_supported, Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleSpeakReply(int position, @NonNull String replyText) {
        if (voiceHelper == null) return;
        int prev = speakingPosition;
        if (voiceHelper.isSpeaking() && prev == position) {
            voiceHelper.stop();
            speakingPosition = RecyclerView.NO_POSITION;
            chatAdapter.setSpeakingPosition(RecyclerView.NO_POSITION);
            chatAdapter.notifyItemChanged(position);
            return;
        }
        speakingPosition = position;
        chatAdapter.setSpeakingPosition(position);
        if (prev != RecyclerView.NO_POSITION && prev >= 0 && prev < messages.size()) {
            chatAdapter.notifyItemChanged(prev);
        }
        chatAdapter.notifyItemChanged(position);
        voiceHelper.speak(replyText, prefs.isBengali());
    }

    private void loadBitmapFromUri(Uri uri) {
        imageDecodeExecutor.execute(() -> {
            Bitmap decoded = decodeDownsampledBitmap(uri, 1024);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || binding == null) return;
                if (decoded != null) {
                    pendingSkyBitmap = decoded;
                    binding.imgPendingSky.setImageBitmap(decoded);
                    binding.layoutImagePreview.setVisibility(View.VISIBLE);
                    if (binding.etPrompt.getText() == null || binding.etPrompt.getText().toString().trim().isEmpty()) {
                        binding.etPrompt.setText(prefs.isBengali()
                                ? "এই ছবিটি বিশ্লেষণ করে বর্তমান আবহাওয়া, কুয়াশা বা মেঘের ধরন ও সতর্কতা বলুন।"
                                : "Analyze this photo for current weather, fog or cloud conditions, and practical advice.");
                    }
                    updateSendButtonState();
                } else {
                    Toast.makeText(this,
                            prefs.isBengali() ? "ছবিটি লোড করা যায়নি।" : "Could not load selected image.",
                            Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    @Nullable
    private Bitmap decodeDownsampledBitmap(@NonNull Uri uri, int maxDimPx) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), uri);
                return ImageDecoder.decodeBitmap(src, (decoder, info, source) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int w = info.getSize().getWidth();
                    int h = info.getSize().getHeight();
                    int maxSide = Math.max(w, h);
                    if (maxSide > maxDimPx && maxSide > 0) {
                        float scale = (float) maxDimPx / maxSide;
                        decoder.setTargetSize(
                                Math.max(1, Math.round(w * scale)),
                                Math.max(1, Math.round(h * scale)));
                    }
                });
            }
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, bounds);
            }
            int sample = 1;
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxSide / (sample * 2) >= maxDimPx) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                return BitmapFactory.decodeStream(is, null, opts);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void clearPendingImage() {
        pendingSkyBitmap = null;
        binding.imgPendingSky.setImageDrawable(null);
        binding.layoutImagePreview.setVisibility(View.GONE);
        updateSendButtonState();
    }

    private void loadActiveWeatherContext() {
        String loc = prefs.getActiveLocationName();
        String admin = prefs.getActiveLocationAdmin();
        String country = prefs.getActiveLocationCountry();
        double lat = prefs.getActiveLat();
        double lon = prefs.getActiveLon();
        String displayLoc = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                loc, admin, country, lat, lon, prefs.isBengali());
        binding.tvLiveContext.setText(displayLoc + " • " + (prefs.isBengali() ? "লাইভ আবহাওয়া লোড হচ্ছে..." : "Loading live weather..."));

        repository.loadWeather(
                loc,
                admin,
                country,
                lat,
                lon,
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot data) {
                        if (isFinishing() || isDestroyed()) return;
                        activeSnapshot = data;
                        updateContextStrip();

                        String extraPrompt = getIntent() != null ? getIntent().getStringExtra(EXTRA_INITIAL_PROMPT) : null;
                        if (extraPrompt != null && !extraPrompt.trim().isEmpty()) {
                            getIntent().removeExtra(EXTRA_INITIAL_PROMPT);
                            sendPrompt(extraPrompt);
                        }
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.tvLiveContext.setText(displayLoc + " • " + message);
                    }
                }
        );
    }

    private void updateContextStrip() {
        if (activeSnapshot == null) return;
        boolean isBn = prefs.isBengali();
        int rainProb = (activeSnapshot.daily != null && !activeSnapshot.daily.isEmpty())
                ? activeSnapshot.daily.get(0).rainProbabilityMax : 0;
        String cleanLoc = com.example.util.BangladeshDistrictNormalizer.formatDisplayLocation(
                activeSnapshot.locationName,
                activeSnapshot.adminArea,
                activeSnapshot.country,
                activeSnapshot.latitude,
                activeSnapshot.longitude,
                isBn);
        String tail;
        if (activeSnapshot.fogSeverity >= com.example.domain.FogAndSunshineAnalyzer.FOG_MODERATE && rainProb < 20) {
            String visStr = String.format(Locale.US, "%.1f", Math.max(0.1, activeSnapshot.visibilityKm));
            tail = isBn
                    ? ("দৃষ্টিসীমা " + com.example.domain.CardSummaryGenerator.toBanglaDigits(visStr) + " কিমি")
                    : ("Vis " + visStr + " km");
        } else {
            tail = (isBn ? "বৃষ্টি " : "Rain ") + rainProb + "%";
        }
        String txt = cleanLoc + " • "
                + WeatherFormatter.formatTemp(activeSnapshot.temperatureC, prefs) + " • "
                + WeatherFormatter.weatherDescription(activeSnapshot.weatherCode, isBn) + " • "
                + tail;
        binding.tvLiveContext.setText(txt);
    }

    private void submitTypedPrompt() {
        String raw = binding.etPrompt.getText() != null ? binding.etPrompt.getText().toString().trim() : "";
        if (raw.isEmpty() && pendingSkyBitmap == null) return;
        if (!AiQuotaManager.isSignedIn()) {
            refreshQuotaUi();
            Toast.makeText(this, R.string.ai_signin_gate_title, Toast.LENGTH_SHORT).show();
            triggerGoogleSignIn(false);
            return;
        }
        binding.etPrompt.setText("");
        sendPrompt(raw);
    }

    private void sendPrompt(String promptText) {
        if (requestInFlight) {
            Toast.makeText(this, R.string.ai_thinking, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!AiQuotaManager.isSignedIn()) {
            refreshQuotaUi();
            Toast.makeText(this, R.string.ai_signin_gate_title, Toast.LENGTH_SHORT).show();
            triggerGoogleSignIn(false);
            return;
        }
        boolean isBn = prefs.isBengali();
        if (AiQuotaManager.isQuotaExhausted(this)) {
            refreshQuotaUi();
            Toast.makeText(this, R.string.ai_quota_limit_banner, Toast.LENGTH_LONG).show();
            return;
        }
        Bitmap attachedImage = pendingSkyBitmap;
        clearPendingImage();

        String sanitized = AiQuotaManager.sanitizePrompt(promptText);
        String displayPrompt = sanitized.isEmpty()
                ? (isBn ? "আকাশের ছবি বিশ্লেষণ করুন (Sky Scan)" : "Analyze sky photo (Sky Scan)")
                : sanitized;

        // Snapshot prior chat turns BEFORE appending this new turn
        List<KaktaruaAiClient.ChatTurn> priorHistory = buildHistoryTurns();

        // Append User bubble
        ChatUiMessage userMsg = new ChatUiMessage(true, displayPrompt, attachedImage);
        boolean hasAttachedImage = attachedImage != null;
        if (hasAttachedImage) {
            userMsg.uploading = true;
            userMsg.uploadPercent = 0;
        }
        int userIndex = messages.size();
        messages.add(userMsg);
        chatAdapter.notifyItemInserted(userIndex);

        // Append Placeholder AI streaming bubble
        String initialAiText = hasAttachedImage
                ? getString(R.string.ai_uploading_photo, formatPercentLabel(0, isBn))
                : getString(R.string.ai_thinking);
        ChatUiMessage aiMsg = new ChatUiMessage(false, initialAiText, null);
        aiMsg.streaming = true;
        int aiIndex = messages.size();
        messages.add(aiMsg);
        chatAdapter.notifyItemInserted(aiIndex);
        updateEmptyVsChatState();
        binding.rvChat.scrollToPosition(aiIndex);

        setBusyState(true);

        // If prompt names another Bangladesh district, fetch its live Open-Meteo forecast first
        BangladeshDirectory.Place mentionedPlace = findMentionedBangladeshDistrict(displayPrompt);
        if (mentionedPlace != null
                && activeSnapshot != null
                && !mentionedPlace.nameEn.equalsIgnoreCase(activeSnapshot.locationName)) {
            repository.loadWeather(
                    mentionedPlace.getDisplayName(isBn),
                    !mentionedPlace.districtEn.isEmpty() ? mentionedPlace.districtEn : mentionedPlace.nameEn,
                    "Bangladesh",
                    mentionedPlace.lat,
                    mentionedPlace.lon,
                    new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                        @Override
                        public void onSuccess(WeatherSnapshot extraSnap) {
                            dispatchToAi(priorHistory, displayPrompt, attachedImage, extraSnap,
                                    userMsg, userIndex, aiMsg, aiIndex, isBn);
                        }

                        @Override
                        public void onError(String message) {
                            dispatchToAi(priorHistory, displayPrompt, attachedImage, null,
                                    userMsg, userIndex, aiMsg, aiIndex, isBn);
                        }
                    }
            );
        } else {
            dispatchToAi(priorHistory, displayPrompt, attachedImage, null,
                    userMsg, userIndex, aiMsg, aiIndex, isBn);
        }
    }

    private void dispatchToAi(List<KaktaruaAiClient.ChatTurn> priorHistory,
                              String prompt,
                              @Nullable Bitmap image,
                              @Nullable WeatherSnapshot extraPlaceSnapshot,
                              ChatUiMessage userBubble,
                              int userIndex,
                              ChatUiMessage aiBubble,
                              int aiIndex,
                              boolean isBn) {
        KaktaruaAiClient.streamChat(
                this,
                priorHistory,
                prompt,
                image,
                activeSnapshot,
                extraPlaceSnapshot,
                isBn,
                new KaktaruaAiClient.StreamCallback() {
                    @Override
                    public void onUploadProgress(int percent) {
                        if (isFinishing() || isDestroyed()) return;
                        if (image != null) {
                            userBubble.uploading = true;
                            userBubble.uploadPercent = Math.max(0, Math.min(100, percent));
                            chatAdapter.notifyItemChanged(userIndex, ChatAdapter.PAYLOAD_UPLOAD_PROGRESS);
                            aiBubble.text = getString(R.string.ai_uploading_photo,
                                    formatPercentLabel(userBubble.uploadPercent, isBn));
                            chatAdapter.notifyItemChanged(aiIndex, ChatAdapter.PAYLOAD_STREAM_CHUNK);
                        }
                    }

                    @Override
                    public void onUploadComplete() {
                        if (isFinishing() || isDestroyed()) return;
                        if (userBubble.uploading) {
                            userBubble.uploading = false;
                            userBubble.uploadPercent = 100;
                            chatAdapter.notifyItemChanged(userIndex, ChatAdapter.PAYLOAD_UPLOAD_PROGRESS);
                        }
                        if (aiBubble.streaming && !aiBubble.receivedChunk) {
                            aiBubble.text = getString(image != null ? R.string.ai_analyzing_photo : R.string.ai_thinking);
                            chatAdapter.notifyItemChanged(aiIndex, ChatAdapter.PAYLOAD_STREAM_CHUNK);
                        }
                    }

                    @Override
                    public void onChunk(String partialFullText) {
                        if (isFinishing() || isDestroyed()) return;
                        if (userBubble.uploading) {
                            userBubble.uploading = false;
                            userBubble.uploadPercent = 100;
                            chatAdapter.notifyItemChanged(userIndex, ChatAdapter.PAYLOAD_UPLOAD_PROGRESS);
                        }
                        aiBubble.receivedChunk = true;
                        aiBubble.text = partialFullText;
                        aiBubble.streaming = true;
                        aiBubble.error = false;
                        chatAdapter.notifyItemChanged(aiIndex, ChatAdapter.PAYLOAD_STREAM_CHUNK);
                        binding.rvChat.scrollToPosition(aiIndex);
                    }

                    @Override
                    public void onComplete(String fullText) {
                        if (isFinishing() || isDestroyed()) return;
                        if (userBubble.uploading) {
                            userBubble.uploading = false;
                            userBubble.uploadPercent = 100;
                            chatAdapter.notifyItemChanged(userIndex, ChatAdapter.PAYLOAD_UPLOAD_PROGRESS);
                        }
                        aiBubble.receivedChunk = true;
                        aiBubble.text = fullText;
                        aiBubble.streaming = false;
                        aiBubble.error = false;
                        chatAdapter.notifyItemChanged(aiIndex);
                        binding.rvChat.scrollToPosition(aiIndex);
                        setBusyState(false);
                        refreshQuotaUi();

                        String locName = activeSnapshot != null
                                ? activeSnapshot.locationName
                                : prefs.getActiveLocationName();
                        historyRepo.saveExchange(activeSessionId, locName, prompt, image, fullText, savedId -> {
                            if (!isFinishing() && !isDestroyed()) {
                                activeSessionId = savedId;
                            }
                        });
                    }

                    @Override
                    public void onError(String userMessage) {
                        if (isFinishing() || isDestroyed()) return;
                        if (userBubble.uploading) {
                            userBubble.uploading = false;
                            chatAdapter.notifyItemChanged(userIndex, ChatAdapter.PAYLOAD_UPLOAD_PROGRESS);
                        }
                        aiBubble.text = userMessage;
                        aiBubble.streaming = false;
                        aiBubble.error = true;
                        chatAdapter.notifyItemChanged(aiIndex);
                        binding.rvChat.scrollToPosition(aiIndex);
                        setBusyState(false);
                        refreshQuotaUi();
                    }
                }
        );
        refreshQuotaUi();
    }

    @NonNull
    private static String formatPercentLabel(int percent, boolean isBn) {
        String raw = percent + "%";
        return isBn ? com.example.domain.CardSummaryGenerator.toBanglaDigits(raw) : raw;
    }

    private void retryLastPrompt() {
        if (requestInFlight || messages.size() < 2) return;
        int lastAiIdx = messages.size() - 1;
        ChatUiMessage lastAi = messages.get(lastAiIdx);
        ChatUiMessage lastUser = messages.get(lastAiIdx - 1);
        if (!lastUser.fromUser || !lastAi.error) return;

        messages.remove(lastAiIdx);
        messages.remove(lastAiIdx - 1);
        chatAdapter.notifyDataSetChanged();
        updateEmptyVsChatState();
        pendingSkyBitmap = lastUser.image;
        sendPrompt(lastUser.text);
    }

    private void copyReplyToClipboard(@NonNull String replyText) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            CharSequence plain = MarkdownFormatter.format(replyText);
            cm.setPrimaryClip(ClipData.newPlainText("Kaktarua AI", plain));
            Toast.makeText(this, R.string.ai_copied_toast, Toast.LENGTH_SHORT).show();
        }
    }

    private List<KaktaruaAiClient.ChatTurn> buildHistoryTurns() {
        List<KaktaruaAiClient.ChatTurn> list = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            ChatUiMessage m = messages.get(i);
            if (m.error || m.streaming) continue;
            list.add(new KaktaruaAiClient.ChatTurn(m.fromUser ? "user" : "model", m.text, m.image));
        }
        return list;
    }

    @Nullable
    private BangladeshDirectory.Place findMentionedBangladeshDistrict(String text) {
        if (text == null) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        for (BangladeshDirectory.Place p : BangladeshDirectory.getAllDistricts()) {
            if (lower.contains(p.nameEn.toLowerCase(Locale.ROOT)) || text.contains(p.nameBn)) {
                return p;
            }
        }
        return null;
    }

    private void setBusyState(boolean busy) {
        requestInFlight = busy;
        updateSendButtonState();
    }

    // =========================================================================
    // CHAT ADAPTER & MODEL
    // =========================================================================

    private static class ChatUiMessage {
        final boolean fromUser;
        String text;
        @Nullable final Bitmap image;
        boolean streaming;
        boolean receivedChunk;
        boolean error;
        boolean uploading;
        int uploadPercent;

        ChatUiMessage(boolean fromUser, String text, @Nullable Bitmap image) {
            this.fromUser = fromUser;
            this.text = text;
            this.image = image;
        }
    }

    private interface CopyListener {
        void onCopy(@NonNull String text);
    }

    private interface SpeakListener {
        void onSpeakToggle(int position, @NonNull String text);
    }

    private static class ChatAdapter extends RecyclerView.Adapter<ChatAdapter.VH> {
        static final String PAYLOAD_STREAM_CHUNK = "stream_chunk";
        static final String PAYLOAD_UPLOAD_PROGRESS = "upload_progress";

        private final List<ChatUiMessage> items;
        private final Runnable onRetry;
        private final CopyListener onCopy;
        private final SpeakListener onSpeak;
        private int speakingPosition = RecyclerView.NO_POSITION;

        ChatAdapter(List<ChatUiMessage> items, Runnable onRetry, CopyListener onCopy, SpeakListener onSpeak) {
            this.items = items;
            this.onRetry = onRetry;
            this.onCopy = onCopy;
            this.onSpeak = onSpeak;
        }

        void setSpeakingPosition(int position) {
            this.speakingPosition = position;
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_ai_message, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position, @NonNull List<Object> payloads) {
            if (!payloads.isEmpty()) {
                ChatUiMessage m = items.get(position);
                if (payloads.contains(PAYLOAD_STREAM_CHUNK)) {
                    h.tvAi.setText(MarkdownFormatter.format(m.text));
                    h.progress.setVisibility(m.streaming ? View.VISIBLE : View.GONE);
                    return;
                }
                if (payloads.contains(PAYLOAD_UPLOAD_PROGRESS)) {
                    bindUploadOverlay(h, m);
                    return;
                }
            }
            super.onBindViewHolder(h, position, payloads);
        }

        private void bindUploadOverlay(@NonNull VH h, @NonNull ChatUiMessage m) {
            if (m.image != null && m.uploading) {
                h.layoutUploadOverlay.setVisibility(View.VISIBLE);
                Context ctx = h.itemView.getContext();
                boolean isBn = new PreferencesManager(ctx).isBengali();
                h.tvUploadStatus.setText(ctx.getString(R.string.ai_uploading_short,
                        formatPercentLabel(m.uploadPercent, isBn)));
            } else {
                h.layoutUploadOverlay.setVisibility(View.GONE);
            }
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            ChatUiMessage m = items.get(position);
            if (m.fromUser) {
                h.userLayout.setVisibility(View.VISIBLE);
                h.aiLayout.setVisibility(View.GONE);
                h.tvUser.setText(MarkdownFormatter.format(m.text));
                if (m.image != null) {
                    h.cardUserAttachment.setVisibility(View.VISIBLE);
                    h.imgUser.setImageBitmap(m.image);
                    bindUploadOverlay(h, m);
                } else {
                    h.cardUserAttachment.setVisibility(View.GONE);
                    h.imgUser.setImageDrawable(null);
                    h.layoutUploadOverlay.setVisibility(View.GONE);
                }
            } else {
                h.userLayout.setVisibility(View.GONE);
                h.aiLayout.setVisibility(View.VISIBLE);
                h.tvAi.setText(MarkdownFormatter.format(m.text));
                h.progress.setVisibility(m.streaming ? View.VISIBLE : View.GONE);

                boolean showActions = !m.streaming && m.text != null && !m.text.trim().isEmpty();
                h.layoutActions.setVisibility(showActions ? View.VISIBLE : View.GONE);
                boolean isSpeakingHere = (position == speakingPosition);
                h.btnSpeak.setVisibility(!m.error ? View.VISIBLE : View.GONE);
                h.btnSpeak.setImageResource(isSpeakingHere ? R.drawable.ic_stop_voice : R.drawable.ic_volume_up);
                h.btnSpeak.setOnClickListener(v -> {
                    int adapterPos = h.getBindingAdapterPosition();
                    if (adapterPos != RecyclerView.NO_POSITION) {
                        onSpeak.onSpeakToggle(adapterPos, m.text);
                    }
                });

                h.btnCopy.setVisibility(!m.error ? View.VISIBLE : View.GONE);
                h.btnCopy.setOnClickListener(v -> onCopy.onCopy(m.text));

                boolean canRetry = m.error && position == items.size() - 1;
                h.btnRetry.setVisibility(canRetry ? View.VISIBLE : View.GONE);
                h.btnRetry.setOnClickListener(v -> onRetry.run());
            }
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final View userLayout, aiLayout, cardUserAttachment, layoutActions, layoutUploadOverlay;
            final TextView tvUser, tvAi, tvUploadStatus;
            final ImageView imgUser;
            final ProgressBar progress;
            final ImageButton btnSpeak, btnCopy;
            final MaterialButton btnRetry;

            VH(@NonNull View itemView) {
                super(itemView);
                userLayout = itemView.findViewById(R.id.layout_user_bubble);
                aiLayout = itemView.findViewById(R.id.layout_ai_bubble);
                cardUserAttachment = itemView.findViewById(R.id.card_user_attachment);
                layoutActions = itemView.findViewById(R.id.layout_ai_actions);
                layoutUploadOverlay = itemView.findViewById(R.id.layout_user_upload_overlay);
                tvUser = itemView.findViewById(R.id.tv_user_message);
                tvAi = itemView.findViewById(R.id.tv_ai_message);
                tvUploadStatus = itemView.findViewById(R.id.tv_user_upload_status);
                imgUser = itemView.findViewById(R.id.img_user_attachment);
                progress = itemView.findViewById(R.id.progress_ai_streaming);
                btnSpeak = itemView.findViewById(R.id.btn_ai_speak);
                btnCopy = itemView.findViewById(R.id.btn_ai_copy);
                btnRetry = itemView.findViewById(R.id.btn_ai_retry);
            }
        }
    }
}
