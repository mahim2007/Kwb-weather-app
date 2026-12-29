package com.example.ui.onboarding;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.bumptech.glide.Glide;
import com.example.R;
import com.example.data.ai.AppCheckHelper;
import com.example.data.firebase.GoogleAuthHelper;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityOnboardingBinding;
import com.example.ui.main.MainActivity;
import com.example.util.DeviceLocationHelper;
import com.example.util.PhoneNumberHintHelper;
import com.google.android.material.card.MaterialCardView;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

/**
 * Streamlined 3-step onboarding for Kaktarua:
 * Step 1: Welcome highlights + Language selection
 * Step 2: 1-Tap Google Sign-In (returning users with existing Firestore profile skip Step 3 immediately!)
 * Step 3: Visual Role selector + Google Phone Number Hint API (new / incomplete accounts only)
 * Location permission is requested natively inside MainActivity before loading weather data.
 */
public class OnboardingActivity extends AppCompatActivity {

    public static final String EXTRA_COMPLETE_PROFILE_ONLY = "extra_complete_profile_only";
    public static final String EXTRA_START_STEP = "extra_start_step";

    private static final String STATE_STEP = "state_onboarding_step";
    private static final String STATE_SIM_UNAVAILABLE = "state_sim_unavailable";
    private static final String STATE_EDITING_PHONE = "state_editing_phone";
    private static final String STATE_HINT_DISMISS_COUNT = "state_hint_dismiss_count";

    private ActivityOnboardingBinding binding;
    private PreferencesManager prefs;

    private int currentStep = 0;
    private boolean completeProfileOnly = false;
    private boolean simAutoDetectUnavailable = false;
    private boolean isEditingPhoneNumber = false;
    private boolean isRequestingPhoneHint = false;
    private boolean isCheckingCloudAccount = false;
    private boolean isSavingProfileCompletion = false;
    private boolean attemptedSilentGoogleThisVisit = false;
    private boolean isSigningInGoogle = false;
    private int hintDismissCount = 0;

    private final ActivityResultLauncher<IntentSenderRequest> phoneHintLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                isRequestingPhoneHint = false;
                if (result.getResultCode() == RESULT_OK) {
                    String extracted = PhoneNumberHintHelper.extractPhoneNumber(this, result);
                    if (extracted != null && PhoneNumberHintHelper.isValidStoredPhoneNumber(extracted)) {
                        simAutoDetectUnavailable = false;
                        isEditingPhoneNumber = false;
                        hintDismissCount = 0;
                        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
                        if (u != null) prefs.ensureProfileBoundToUid(u.getUid());
                        prefs.setUserPhoneNumber(extracted, "GOOGLE_HINT");
                        renderStep3PhoneState(null);
                        return;
                    }
                }
                hintDismissCount++;
                if (hintDismissCount >= 2) {
                    simAutoDetectUnavailable = true;
                    isEditingPhoneNumber = true;
                    renderStep3PhoneState(getString(R.string.phone_hint_manual_unlocked_note));
                    binding.etManualPhoneFallback.requestFocus();
                } else {
                    renderStep3PhoneState(getString(R.string.phone_hint_dismissed_inline));
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EdgeToEdge.enable(this);
        super.onCreate(savedInstanceState);
        AppCheckHelper.configureAppCheck(this, getIntent());
        binding = ActivityOnboardingBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        ViewCompat.setOnApplyWindowInsetsListener(binding.onboardingRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        prefs = new PreferencesManager(this);
        prefs.syncOrApplySavedLanguage(this);
        prefs.setOutreachConsentGranted(true);

        completeProfileOnly = getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_COMPLETE_PROFILE_ONLY, false);

        FirebaseUser signedIn = FirebaseAuth.getInstance().getCurrentUser();
        if (signedIn != null) {
            prefs.ensureProfileBoundToUid(signedIn.getUid());
        }

        if (savedInstanceState != null) {
            currentStep = Math.min(2, savedInstanceState.getInt(STATE_STEP, completeProfileOnly ? 2 : 0));
            simAutoDetectUnavailable = savedInstanceState.getBoolean(STATE_SIM_UNAVAILABLE, false);
            isEditingPhoneNumber = savedInstanceState.getBoolean(STATE_EDITING_PHONE, false);
            hintDismissCount = savedInstanceState.getInt(STATE_HINT_DISMISS_COUNT, 0);
        } else if (completeProfileOnly) {
            currentStep = 2;
        } else if (getIntent() != null && getIntent().hasExtra(EXTRA_START_STEP)) {
            currentStep = Math.max(0, Math.min(2, getIntent().getIntExtra(EXTRA_START_STEP, 0)));
        }

        if (completeProfileOnly && signedIn != null) {
            hydrateProfileFromCloudAndRefreshIfOnStep3();
        }

        // Top back navigation
        binding.btnStepBack.setOnClickListener(v -> navigateBackStep());

        // Step 1: Tactile Language Cards
        binding.cardLangBn.setOnClickListener(v -> selectLanguage("bn"));
        binding.cardLangEn.setOnClickListener(v -> selectLanguage("en"));
        updateLanguageCardsUi();

        // Step 2: Mandatory 1-Tap Google Sign-In
        binding.btnOnboardingGoogleSignin.setOnClickListener(v -> triggerInteractiveGoogleSignIn());

        // Step 3: Visual Occupation Cards + Clean Google Phone Number Hint Picker
        binding.cardOccFarmer.setOnClickListener(v -> selectOccupation("FARMER"));
        binding.cardOccGeneral.setOnClickListener(v -> selectOccupation("GENERAL"));
        binding.cardOccBusiness.setOnClickListener(v -> selectOccupation("BUSINESS"));
        updateOccupationCardsUi();

        binding.btnPickSimNumber.setOnClickListener(v -> launchPhoneNumberHint(false));
        binding.btnChangeSimNumber.setOnClickListener(v -> launchPhoneNumberHint(true));
        binding.btnCancelPhoneEdit.setOnClickListener(v -> {
            isEditingPhoneNumber = false;
            binding.tilManualPhoneFallback.setError(null);
            renderStep3PhoneState(null);
        });
        binding.etManualPhoneFallback.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (binding.tilManualPhoneFallback.getError() != null) {
                    binding.tilManualPhoneFallback.setError(null);
                }
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        // Pinned Primary CTA
        binding.btnNextStep.setOnClickListener(v -> handleNextStepClick());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (isSigningInGoogle || isCheckingCloudAccount || isSavingProfileCompletion) return;
                if (completeProfileOnly) {
                    moveTaskToBack(true);
                    return;
                }
                if (currentStep > 0) {
                    navigateBackStep();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        renderStep(false);
    }

    @Override
    protected void onStart() {
        super.onStart();
        com.example.ui.common.AppTelemetryManager.sendImmediateHeartbeat(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentStep == 1) {
            renderStep2GoogleState();
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_STEP, currentStep);
        outState.putBoolean(STATE_SIM_UNAVAILABLE, simAutoDetectUnavailable);
        outState.putBoolean(STATE_EDITING_PHONE, isEditingPhoneNumber);
        outState.putInt(STATE_HINT_DISMISS_COUNT, hintDismissCount);
    }

    private void selectLanguage(@NonNull String langCode) {
        if (!langCode.equals(prefs.getLanguage())) {
            prefs.setLanguage(langCode);
            updateLanguageCardsUi();
        }
    }

    private void updateLanguageCardsUi() {
        boolean isBn = prefs.isBengali();
        styleSelectableCard(binding.cardLangBn, isBn);
        styleSelectableCard(binding.cardLangEn, !isBn);
        binding.imgLangBnCheck.setVisibility(isBn ? View.VISIBLE : View.INVISIBLE);
        binding.imgLangEnCheck.setVisibility(isBn ? View.INVISIBLE : View.VISIBLE);
    }

    private void selectOccupation(@NonNull String occ) {
        prefs.setUserOccupation(occ);
        updateOccupationCardsUi();
    }

    private void updateOccupationCardsUi() {
        String occ = prefs.getUserOccupation();
        styleSelectableCard(binding.cardOccFarmer, "FARMER".equals(occ));
        styleSelectableCard(binding.cardOccGeneral, "GENERAL".equals(occ));
        styleSelectableCard(binding.cardOccBusiness, "BUSINESS".equals(occ));
    }

    private void styleSelectableCard(@NonNull MaterialCardView card, boolean selected) {
        int bgColor = ContextCompat.getColor(this,
                selected ? R.color.onboarding_card_selected_bg : R.color.onboarding_card_bg);
        int strokeColor = ContextCompat.getColor(this,
                selected ? R.color.onboarding_card_selected_stroke : R.color.onboarding_card_stroke);
        float density = getResources().getDisplayMetrics().density;
        card.setCardBackgroundColor(bgColor);
        card.setStrokeColor(strokeColor);
        card.setStrokeWidth(Math.round((selected ? 2f : 1f) * density));
    }

    private void navigateBackStep() {
        if (completeProfileOnly || isSigningInGoogle || isCheckingCloudAccount || isSavingProfileCompletion || currentStep <= 0) {
            return;
        }
        isEditingPhoneNumber = false;
        currentStep--;
        renderStep(true);
    }

    private void updateProgressHeader() {
        binding.stepBar1.setBackgroundResource(R.drawable.bg_step_pill_active);
        binding.stepBar2.setBackgroundResource(currentStep >= 1
                ? R.drawable.bg_step_pill_active : R.drawable.bg_step_pill_inactive);
        binding.stepBar3.setBackgroundResource(currentStep >= 2
                ? R.drawable.bg_step_pill_active : R.drawable.bg_step_pill_inactive);
        binding.stepBar4.setVisibility(View.GONE);
        binding.btnStepBack.setVisibility((!completeProfileOnly && currentStep > 0) ? View.VISIBLE : View.INVISIBLE);

        String stepNum = formatStepDigit(currentStep + 1);
        binding.tvStepBadge.setText(getString(R.string.onboarding_step_counter, stepNum));
    }

    @NonNull
    private String formatStepDigit(int stepOneBased) {
        if (!prefs.isBengali()) {
            return String.valueOf(stepOneBased);
        }
        switch (stepOneBased) {
            case 1: return "১";
            case 2: return "২";
            case 3: return "৩";
            default: return String.valueOf(stepOneBased);
        }
    }

    private void animateStepReveal() {
        binding.layoutStepContent.animate().cancel();
        binding.layoutStepContent.setAlpha(0f);
        binding.layoutStepContent.setTranslationY(24f);
        binding.layoutStepContent.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(230L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void renderStep(boolean animate) {
        updateProgressHeader();

        binding.layoutLanguageSelector.setVisibility(View.GONE);
        binding.layoutGoogleSigninStep.setVisibility(View.GONE);
        binding.layoutPhoneOccupationStep.setVisibility(View.GONE);
        binding.layoutLocationStep.setVisibility(View.GONE);

        if (currentStep == 0) {
            binding.cardStepBrandLogo.setVisibility(View.VISIBLE);
            binding.frameStepIconBadge.setVisibility(View.GONE);
            binding.tvOnboardingTitle.setText(R.string.brand_title);
            binding.tvOnboardingDesc.setText(R.string.onboarding_lang_subtitle);
            binding.layoutLanguageSelector.setVisibility(View.VISIBLE);
            updateLanguageCardsUi();
            binding.btnNextStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setEnabled(true);
            binding.btnNextStep.setText(R.string.btn_next);
        } else if (currentStep == 1) {
            binding.cardStepBrandLogo.setVisibility(View.GONE);
            binding.frameStepIconBadge.setVisibility(View.VISIBLE);
            binding.imgStepIcon.setImageResource(R.drawable.ic_shield_check);
            binding.tvOnboardingTitle.setText(R.string.onboarding_google_title);
            binding.tvOnboardingDesc.setText(R.string.onboarding_google_desc);
            binding.layoutGoogleSigninStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setText(R.string.btn_next);
            renderStep2GoogleState();

            if (!attemptedSilentGoogleThisVisit && FirebaseAuth.getInstance().getCurrentUser() == null) {
                attemptedSilentGoogleThisVisit = true;
                GoogleAuthHelper.attemptSilentSignIn(this, () -> {
                    if (!isFinishing() && !isDestroyed() && currentStep == 1) {
                        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
                        if (u != null) prefs.ensureProfileBoundToUid(u.getUid());
                        renderStep2GoogleState();
                    }
                }, () -> {
                    // User taps Sign in with Google
                });
            }
        } else {
            binding.cardStepBrandLogo.setVisibility(View.GONE);
            binding.frameStepIconBadge.setVisibility(View.VISIBLE);
            binding.imgStepIcon.setImageResource(R.drawable.ic_phone);
            binding.tvOnboardingTitle.setText(completeProfileOnly
                    ? R.string.onboarding_complete_profile_title
                    : R.string.onboarding_step2_title);
            binding.tvOnboardingDesc.setText(completeProfileOnly
                    ? R.string.onboarding_complete_profile_desc
                    : R.string.onboarding_step2_desc);
            binding.layoutPhoneOccupationStep.setVisibility(View.VISIBLE);
            updateOccupationCardsUi();
            binding.btnNextStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setEnabled(!isSavingProfileCompletion);
            binding.btnNextStep.setText(R.string.btn_save_and_continue);
            renderStep3PhoneState(null);
        }

        if (animate) {
            animateStepReveal();
        }
        binding.onboardingRoot.smoothScrollTo(0, 0);
    }

    /**
     * Read-only hydration from Firestore so signing into Google on Step 2 detects returning users
     * immediately and skips Step 3 without creating an incomplete CRM record for brand-new users.
     */
    private void hydrateProfileFromCloudAndRefreshIfOnStep3() {
        WeatherRepository.getInstance(this).getFirestore().hydrateExistingUserProfile(prefs, () -> {
            if (isFinishing() || isDestroyed()) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (completeProfileOnly && prefs.hasCompleteUserProfile()) {
                    completeOnboardingImmediate();
                    return;
                }
                if (currentStep == 2) {
                    updateOccupationCardsUi();
                    if (!isEditingPhoneNumber && !isRequestingPhoneHint) {
                        renderStep3PhoneState(null);
                    }
                }
            });
        });
    }

    /**
     * After Google Sign-In on Step 2, check Firestore once (read-only):
     * - Returning Gmail with existing phone & occupation -> enter MainActivity immediately (skip Step 3!).
     * - Brand-new or incomplete Gmail -> proceed to Step 3 to capture primary role & phone once.
     */
    private void verifyCloudAccountAndAdvanceFromStep2() {
        if (isCheckingCloudAccount) return;
        FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
        if (u == null) {
            triggerInteractiveGoogleSignIn();
            return;
        }
        prefs.ensureProfileBoundToUid(u.getUid());
        isCheckingCloudAccount = true;
        renderStep2GoogleState();

        WeatherRepository.getInstance(this).getFirestore().hydrateExistingUserProfile(prefs, () -> {
            if (isFinishing() || isDestroyed()) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                isCheckingCloudAccount = false;
                if (prefs.hasCompleteUserProfile()) {
                    // Returning user already registered in Firestore -> instant entry without re-asking phone/role!
                    completeOnboardingImmediate();
                } else {
                    currentStep = 2;
                    renderStep(true);
                }
            });
        });
    }

    private void renderStep2GoogleState() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user != null) {
            binding.btnOnboardingGoogleSignin.setVisibility(View.GONE);
            binding.layoutGoogleLoading.setVisibility(isCheckingCloudAccount ? View.VISIBLE : View.GONE);
            binding.cardGoogleVerified.setVisibility(View.VISIBLE);
            String name = user.getDisplayName() != null && !user.getDisplayName().trim().isEmpty()
                    ? user.getDisplayName() : "Kaktarua Member";
            binding.tvGoogleName.setText(name);
            binding.tvGoogleEmail.setText(user.getEmail() != null ? user.getEmail() : user.getUid());
            if (user.getPhotoUrl() != null) {
                Glide.with(this).load(user.getPhotoUrl()).circleCrop()
                        .placeholder(R.drawable.img_kaktarua_icon_fg).into(binding.imgGoogleAvatar);
            } else {
                binding.imgGoogleAvatar.setImageResource(R.drawable.img_kaktarua_icon_fg);
            }
            binding.btnNextStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setEnabled(!isCheckingCloudAccount);
        } else {
            binding.btnOnboardingGoogleSignin.setVisibility(View.VISIBLE);
            binding.btnOnboardingGoogleSignin.setEnabled(!isSigningInGoogle);
            binding.layoutGoogleLoading.setVisibility(isSigningInGoogle ? View.VISIBLE : View.GONE);
            binding.cardGoogleVerified.setVisibility(View.GONE);
            binding.btnNextStep.setVisibility(View.GONE);
        }
    }

    private void triggerInteractiveGoogleSignIn() {
        if (isSigningInGoogle || isCheckingCloudAccount) return;
        isSigningInGoogle = true;
        renderStep2GoogleState();

        GoogleAuthHelper.signInInteractive(this, new GoogleAuthHelper.AuthCallback() {
            @Override
            public void onSuccess(FirebaseUser user) {
                if (isFinishing() || isDestroyed()) return;
                isSigningInGoogle = false;
                if (user != null) {
                    prefs.ensureProfileBoundToUid(user.getUid());
                }
                renderStep2GoogleState();
                verifyCloudAccountAndAdvanceFromStep2();
            }

            @Override
            public void onCancelled() {
                if (isFinishing() || isDestroyed()) return;
                isSigningInGoogle = false;
                renderStep2GoogleState();
                Toast.makeText(OnboardingActivity.this, R.string.onboarding_google_required_toast, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                isSigningInGoogle = false;
                renderStep2GoogleState();
                Toast.makeText(OnboardingActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void renderStep3PhoneState(@Nullable String noticeText) {
        String phone = prefs.getUserPhoneNumber();
        boolean hasSavedPhone = PhoneNumberHintHelper.isValidStoredPhoneNumber(phone);
        boolean showVerifiedCard = hasSavedPhone && !isEditingPhoneNumber;

        binding.layoutPhoneLoading.setVisibility(isRequestingPhoneHint ? View.VISIBLE : View.GONE);
        binding.btnPickSimNumber.setEnabled(!isRequestingPhoneHint && !isSavingProfileCompletion);
        binding.btnChangeSimNumber.setEnabled(!isRequestingPhoneHint && !isSavingProfileCompletion);

        if (showVerifiedCard) {
            binding.btnPickSimNumber.setVisibility(View.GONE);
            binding.cardPhoneVerified.setVisibility(View.VISIBLE);
            binding.tvSelectedPhoneNumber.setText(phone);
            String src = prefs.getUserPhoneSource();
            if ("GOOGLE_HINT".equals(src)) {
                binding.tvPhoneVerifiedBadge.setText(R.string.phone_verified_sim_badge);
            } else if ("MANUAL_FALLBACK".equals(src)) {
                binding.tvPhoneVerifiedBadge.setText(R.string.phone_manual_saved_badge);
            } else {
                binding.tvPhoneVerifiedBadge.setText(R.string.phone_saved_account_badge);
            }
            binding.cardPhoneHintNotice.setVisibility(View.GONE);
            binding.layoutManualPhoneWrap.setVisibility(View.GONE);
            binding.tilManualPhoneFallback.setError(null);
        } else {
            binding.btnPickSimNumber.setVisibility(View.VISIBLE);
            binding.cardPhoneVerified.setVisibility(View.GONE);

            if (noticeText != null && !noticeText.isEmpty()) {
                binding.tvPhoneHintNotice.setText(noticeText);
                binding.cardPhoneHintNotice.setVisibility(View.VISIBLE);
            } else if (simAutoDetectUnavailable) {
                binding.tvPhoneHintNotice.setText(R.string.phone_no_sim_device_note);
                binding.cardPhoneHintNotice.setVisibility(View.VISIBLE);
            } else {
                binding.cardPhoneHintNotice.setVisibility(View.GONE);
            }

            boolean showManual = simAutoDetectUnavailable;
            binding.layoutManualPhoneWrap.setVisibility(showManual ? View.VISIBLE : View.GONE);
            binding.btnCancelPhoneEdit.setVisibility(showManual && hasSavedPhone ? View.VISIBLE : View.GONE);
        }
    }

    private void handleNextStepClick() {
        if (isSavingProfileCompletion || isCheckingCloudAccount) return;
        if (currentStep == 0) {
            currentStep = 1;
            renderStep(true);
        } else if (currentStep == 1) {
            if (FirebaseAuth.getInstance().getCurrentUser() == null) {
                Toast.makeText(this, R.string.onboarding_google_required_toast, Toast.LENGTH_SHORT).show();
                triggerInteractiveGoogleSignIn();
                return;
            }
            verifyCloudAccountAndAdvanceFromStep2();
        } else {
            String occ = prefs.getUserOccupation();
            if ("UNSPECIFIED".equals(occ)) {
                Toast.makeText(this, R.string.occupation_required_toast, Toast.LENGTH_SHORT).show();
                return;
            }
            boolean hasSavedPhone = prefs.hasValidPhoneNumber();
            boolean needsPhoneEntry = !hasSavedPhone || isEditingPhoneNumber;

            if (needsPhoneEntry) {
                if (simAutoDetectUnavailable) {
                    CharSequence rawInput = binding.etManualPhoneFallback.getText();
                    String validated = PhoneNumberHintHelper.validateFallbackPhoneNumber(
                            rawInput != null ? rawInput.toString() : null);
                    if (validated == null) {
                        binding.tilManualPhoneFallback.setError(getString(R.string.phone_fallback_invalid_error));
                        binding.etManualPhoneFallback.requestFocus();
                        return;
                    }
                    binding.tilManualPhoneFallback.setError(null);
                    isEditingPhoneNumber = false;
                    FirebaseUser u = FirebaseAuth.getInstance().getCurrentUser();
                    if (u != null) prefs.ensureProfileBoundToUid(u.getUid());
                    prefs.setUserPhoneNumber(validated, "MANUAL_FALLBACK");
                    renderStep3PhoneState(null);
                } else {
                    Toast.makeText(this, R.string.phone_hint_required_toast, Toast.LENGTH_SHORT).show();
                    launchPhoneNumberHint(isEditingPhoneNumber);
                    return;
                }
            }
            prefs.setOutreachConsentGranted(true);
            saveProfileAndEnterMain();
        }
    }

    private void saveProfileAndEnterMain() {
        isSavingProfileCompletion = true;
        binding.btnNextStep.setEnabled(false);
        prefs.setOnboardingDone(true);

        final boolean[] navigated = {false};
        Runnable proceed = () -> {
            if (navigated[0] || isFinishing() || isDestroyed()) return;
            navigated[0] = true;
            completeOnboardingImmediate();
        };

        WeatherRepository.getInstance(this).getFirestore()
                .syncUserProfileForced(prefs, () -> runOnUiThread(proceed));
        // Safety timeout so slow mobile networks never freeze transition while profileSyncPending retries in MainActivity
        binding.onboardingRoot.postDelayed(proceed, 2500L);
    }

    private void completeOnboardingImmediate() {
        prefs.setOnboardingDone(true);
        Intent main = new Intent(this, MainActivity.class);
        main.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        AppCheckHelper.forwardDebugTokenExtra(getIntent(), main);
        startActivity(main);
        finish();
    }

    private void launchPhoneNumberHint(boolean initiatedFromChangeButton) {
        if (isRequestingPhoneHint || isSavingProfileCompletion) return;
        isRequestingPhoneHint = true;
        isEditingPhoneNumber = true;
        renderStep3PhoneState(null);

        PhoneNumberHintHelper.requestPhoneHint(this, phoneHintLauncher, new PhoneNumberHintHelper.LaunchCallback() {
            @Override
            public void onLaunched() {
                if (isFinishing() || isDestroyed()) return;
                binding.btnPickSimNumber.setEnabled(true);
                binding.btnChangeSimNumber.setEnabled(true);
            }

            @Override
            public void onUnavailable(@NonNull PhoneNumberHintHelper.UnavailableReason reason, @NonNull String detail) {
                if (isFinishing() || isDestroyed()) return;
                isRequestingPhoneHint = false;
                simAutoDetectUnavailable = true;
                isEditingPhoneNumber = true;
                if (initiatedFromChangeButton) {
                    String existing = prefs.getUserPhoneNumber();
                    if (existing != null && !existing.isEmpty()
                            && (binding.etManualPhoneFallback.getText() == null
                            || binding.etManualPhoneFallback.getText().length() == 0)) {
                        binding.etManualPhoneFallback.setText(existing);
                        binding.etManualPhoneFallback.setSelection(existing.length());
                    }
                }
                String note = (reason == PhoneNumberHintHelper.UnavailableReason.PLAY_SERVICES_UNAVAILABLE)
                        ? getString(R.string.phone_play_services_note)
                        : getString(R.string.phone_no_sim_device_note);
                renderStep3PhoneState(note);
                binding.etManualPhoneFallback.requestFocus();
            }
        });
    }
}
