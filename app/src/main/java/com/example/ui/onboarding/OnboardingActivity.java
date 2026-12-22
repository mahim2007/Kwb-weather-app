package com.example.ui.onboarding;

import android.Manifest;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.View;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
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
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

/**
 * Clean, minimal 4-step mandatory onboarding for Kaktarua:
 * Step 1: Language selection
 * Step 2: Mandatory 1-Tap Google Sign-In
 * Step 3: Mandatory 1-Tap Occupation + Strict Google Phone Number Hint API (auto-reprompts on dismiss, no bypass)
 * Step 4: Mandatory Current GPS Location -> Immediate Cloud Firestore sync
 */
public class OnboardingActivity extends AppCompatActivity {

    private static final String STATE_STEP = "state_onboarding_step";
    private static final String STATE_LOCATION_DENIED_COUNT = "state_loc_denied_count";
    private static final String STATE_SIM_UNAVAILABLE = "state_sim_unavailable";
    private static final int MAX_AUTO_REPROMPT_ON_DISMISS = 3;

    private ActivityOnboardingBinding binding;
    private PreferencesManager prefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingPhoneHintRunnable;

    private int currentStep = 0;
    private int phoneDismissAutoRetryCount = 0;
    private boolean simAutoDetectUnavailable = false;
    private boolean autoPromptedPhoneHintThisVisit = false;
    private boolean attemptedSilentGoogleThisVisit = false;
    private boolean isSigningInGoogle = false;
    private boolean isDetectingGps = false;
    private int locationDeniedCount = 0;

    private final ActivityResultLauncher<IntentSenderRequest> phoneHintLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                String extracted = PhoneNumberHintHelper.extractPhoneNumber(this, result);
                if (extracted != null && !extracted.isEmpty()) {
                    cancelPendingPhoneHint();
                    phoneDismissAutoRetryCount = 0;
                    simAutoDetectUnavailable = false;
                    prefs.setUserPhoneNumber(extracted, "GOOGLE_HINT");
                    renderStep3PhoneState(null);
                    // Sync immediately since user is already signed in
                    WeatherRepository.getInstance(this).getFirestore().syncUserProfile(prefs);
                } else {
                    // User dismissed or cancelled the popup: show clear required hint and auto-reopen popup
                    simAutoDetectUnavailable = false;
                    renderStep3PhoneState(getString(R.string.phone_hint_dismissed_inline));
                    Toast.makeText(this, R.string.phone_hint_required_toast, Toast.LENGTH_SHORT).show();
                    if (currentStep == 2 && phoneDismissAutoRetryCount < MAX_AUTO_REPROMPT_ON_DISMISS) {
                        phoneDismissAutoRetryCount++;
                        schedulePhoneNumberHint(950L);
                    }
                }
            });

    private final ActivityResultLauncher<String[]> locationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                Boolean fine = result.get(Manifest.permission.ACCESS_FINE_LOCATION);
                Boolean coarse = result.get(Manifest.permission.ACCESS_COARSE_LOCATION);
                if (Boolean.TRUE.equals(fine) || Boolean.TRUE.equals(coarse)) {
                    locationDeniedCount = 0;
                    binding.cardGpsRequiredNote.setVisibility(View.GONE);
                    binding.btnOpenAppSettings.setVisibility(View.GONE);
                    detectGpsAndComplete();
                } else {
                    locationDeniedCount++;
                    binding.cardGpsRequiredNote.setVisibility(View.VISIBLE);
                    boolean permanentlyDenied = locationDeniedCount >= 2
                            || (!shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
                            && !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION));
                    binding.btnOpenAppSettings.setVisibility(permanentlyDenied ? View.VISIBLE : View.GONE);
                    Toast.makeText(this, R.string.onboarding_gps_required_note, Toast.LENGTH_LONG).show();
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
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        prefs = new PreferencesManager(this);
        prefs.syncOrApplySavedLanguage(this);
        // Silently ensure default advisory flag is enabled without cluttering onboarding UI
        prefs.setOutreachConsentGranted(true);

        if (savedInstanceState != null) {
            currentStep = savedInstanceState.getInt(STATE_STEP, 0);
            locationDeniedCount = savedInstanceState.getInt(STATE_LOCATION_DENIED_COUNT, 0);
            simAutoDetectUnavailable = savedInstanceState.getBoolean(STATE_SIM_UNAVAILABLE, false);
        }

        // Top minimal back navigation
        binding.btnStepBack.setOnClickListener(v -> navigateBackStep());

        // Step 1: Instant Language Switch
        binding.toggleOnboardingLanguage.check(prefs.isBengali() ? R.id.btn_lang_bn : R.id.btn_lang_en);
        binding.toggleOnboardingLanguage.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String selectedLang = (checkedId == R.id.btn_lang_en) ? "en" : "bn";
            if (!selectedLang.equals(prefs.getLanguage())) {
                prefs.setLanguage(selectedLang);
            }
        });

        // Step 2: Mandatory 1-Tap Google Sign-In
        binding.btnOnboardingGoogleSignin.setOnClickListener(v -> triggerInteractiveGoogleSignIn());

        // Step 3: 1-Tap Occupation + Strict Mandatory Google Phone Number Hint
        restoreOccupationSelection();
        binding.toggleOccupation.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.btn_occ_farmer) {
                prefs.setUserOccupation("FARMER");
            } else if (checkedId == R.id.btn_occ_general) {
                prefs.setUserOccupation("GENERAL");
            } else if (checkedId == R.id.btn_occ_business) {
                prefs.setUserOccupation("BUSINESS");
            }
        });

        binding.btnPickSimNumber.setOnClickListener(v -> {
            phoneDismissAutoRetryCount = 0;
            launchPhoneNumberHint();
        });
        binding.btnChangeSimNumber.setOnClickListener(v -> {
            phoneDismissAutoRetryCount = 0;
            launchPhoneNumberHint();
        });

        // Step 4: Mandatory GPS Location Permission
        binding.btnAllowGps.setOnClickListener(v -> requestLocationPermissionOrFetch());
        binding.btnOpenAppSettings.setOnClickListener(v -> openAppSettings());

        // Pinned Primary CTA
        binding.btnNextStep.setOnClickListener(v -> handleNextStepClick());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (isDetectingGps || isSigningInGoogle) return;
                if (currentStep > 0) {
                    navigateBackStep();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        renderStep();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (currentStep == 1) {
            renderStep2GoogleState();
        } else if (currentStep == 3 && !isDetectingGps && DeviceLocationHelper.hasLocationPermission(this)) {
            binding.cardGpsRequiredNote.setVisibility(View.GONE);
            binding.btnOpenAppSettings.setVisibility(View.GONE);
            detectGpsAndComplete();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        cancelPendingPhoneHint();
    }

    @Override
    protected void onDestroy() {
        cancelPendingPhoneHint();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_STEP, currentStep);
        outState.putInt(STATE_LOCATION_DENIED_COUNT, locationDeniedCount);
        outState.putBoolean(STATE_SIM_UNAVAILABLE, simAutoDetectUnavailable);
    }

    private void navigateBackStep() {
        if (isDetectingGps || isSigningInGoogle || currentStep <= 0) return;
        cancelPendingPhoneHint();
        currentStep--;
        renderStep();
    }

    private void updateProgressBars() {
        binding.stepBar1.setBackgroundResource(R.drawable.bg_step_pill_active);
        binding.stepBar2.setBackgroundResource(currentStep >= 1
                ? R.drawable.bg_step_pill_active : R.drawable.bg_step_pill_inactive);
        binding.stepBar3.setBackgroundResource(currentStep >= 2
                ? R.drawable.bg_step_pill_active : R.drawable.bg_step_pill_inactive);
        binding.stepBar4.setBackgroundResource(currentStep >= 3
                ? R.drawable.bg_step_pill_active : R.drawable.bg_step_pill_inactive);
        binding.btnStepBack.setVisibility(currentStep > 0 ? View.VISIBLE : View.INVISIBLE);
    }

    private void restoreOccupationSelection() {
        String occ = prefs.getUserOccupation();
        if ("FARMER".equals(occ)) {
            binding.toggleOccupation.check(R.id.btn_occ_farmer);
        } else if ("GENERAL".equals(occ)) {
            binding.toggleOccupation.check(R.id.btn_occ_general);
        } else if ("BUSINESS".equals(occ)) {
            binding.toggleOccupation.check(R.id.btn_occ_business);
        }
    }

    private void renderStep() {
        cancelPendingPhoneHint();
        updateProgressBars();

        binding.layoutLanguageSelector.setVisibility(View.GONE);
        binding.layoutGoogleSigninStep.setVisibility(View.GONE);
        binding.layoutPhoneOccupationStep.setVisibility(View.GONE);
        binding.layoutLocationStep.setVisibility(View.GONE);

        if (currentStep == 0) {
            binding.cardStepBrandLogo.setVisibility(View.VISIBLE);
            binding.cardStepIconBadge.setVisibility(View.GONE);
            binding.tvOnboardingTitle.setText(R.string.brand_title);
            binding.tvOnboardingDesc.setText(R.string.onboarding_lang_subtitle);
            binding.layoutLanguageSelector.setVisibility(View.VISIBLE);
            binding.btnNextStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setEnabled(true);
            binding.btnNextStep.setText(R.string.btn_next);
        } else if (currentStep == 1) {
            binding.cardStepBrandLogo.setVisibility(View.GONE);
            binding.cardStepIconBadge.setVisibility(View.VISIBLE);
            binding.imgStepIcon.setImageResource(R.drawable.ic_nav_profile);
            binding.tvOnboardingTitle.setText(R.string.onboarding_google_title);
            binding.tvOnboardingDesc.setText(R.string.onboarding_google_desc);
            binding.layoutGoogleSigninStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setText(R.string.btn_next);
            renderStep2GoogleState();

            if (!attemptedSilentGoogleThisVisit && FirebaseAuth.getInstance().getCurrentUser() == null) {
                attemptedSilentGoogleThisVisit = true;
                GoogleAuthHelper.attemptSilentSignIn(this, () -> {
                    if (!isFinishing() && !isDestroyed() && currentStep == 1) {
                        renderStep2GoogleState();
                    }
                }, () -> {
                    // User taps Sign in with Google
                });
            }
        } else if (currentStep == 2) {
            binding.cardStepBrandLogo.setVisibility(View.GONE);
            binding.cardStepIconBadge.setVisibility(View.VISIBLE);
            binding.imgStepIcon.setImageResource(R.drawable.ic_phone);
            binding.tvOnboardingTitle.setText(R.string.onboarding_step2_title);
            binding.tvOnboardingDesc.setText(R.string.onboarding_step2_desc);
            binding.layoutPhoneOccupationStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setEnabled(true);
            binding.btnNextStep.setText(R.string.btn_next);
            renderStep3PhoneState(null);

            if (!autoPromptedPhoneHintThisVisit && prefs.getUserPhoneNumber().isEmpty()) {
                autoPromptedPhoneHintThisVisit = true;
                phoneDismissAutoRetryCount = 0;
                schedulePhoneNumberHint(320L);
            }
        } else {
            binding.cardStepBrandLogo.setVisibility(View.GONE);
            binding.cardStepIconBadge.setVisibility(View.VISIBLE);
            binding.imgStepIcon.setImageResource(R.drawable.ic_gps);
            binding.tvOnboardingTitle.setText(R.string.onboarding_step3_title);
            binding.tvOnboardingDesc.setText(R.string.onboarding_step3_desc);
            binding.layoutLocationStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setVisibility(View.GONE);
        }
    }

    private void renderStep2GoogleState() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user != null) {
            binding.btnOnboardingGoogleSignin.setVisibility(View.GONE);
            binding.layoutGoogleLoading.setVisibility(View.GONE);
            binding.cardGoogleVerified.setVisibility(View.VISIBLE);
            String name = user.getDisplayName() != null && !user.getDisplayName().trim().isEmpty()
                    ? user.getDisplayName() : "Kaktarua Member";
            binding.tvGoogleName.setText(name);
            binding.tvGoogleEmail.setText(user.getEmail() != null ? user.getEmail() : user.getUid());
            if (user.getPhotoUrl() != null) {
                Glide.with(this).load(user.getPhotoUrl()).circleCrop()
                        .placeholder(R.drawable.img_meghdoot_icon_fg).into(binding.imgGoogleAvatar);
            } else {
                binding.imgGoogleAvatar.setImageResource(R.drawable.img_meghdoot_icon_fg);
            }
            binding.btnNextStep.setVisibility(View.VISIBLE);
            binding.btnNextStep.setEnabled(true);
        } else {
            binding.btnOnboardingGoogleSignin.setVisibility(View.VISIBLE);
            binding.btnOnboardingGoogleSignin.setEnabled(!isSigningInGoogle);
            binding.layoutGoogleLoading.setVisibility(isSigningInGoogle ? View.VISIBLE : View.GONE);
            binding.cardGoogleVerified.setVisibility(View.GONE);
            binding.btnNextStep.setVisibility(View.GONE);
        }
    }

    private void triggerInteractiveGoogleSignIn() {
        if (isSigningInGoogle) return;
        isSigningInGoogle = true;
        renderStep2GoogleState();

        GoogleAuthHelper.signInInteractive(this, new GoogleAuthHelper.AuthCallback() {
            @Override
            public void onSuccess(FirebaseUser user) {
                if (isFinishing() || isDestroyed()) return;
                isSigningInGoogle = false;
                WeatherRepository.getInstance(OnboardingActivity.this).getFirestore().syncUserProfile(prefs);
                renderStep2GoogleState();
                currentStep = 2;
                renderStep();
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

    private void renderStep3PhoneState(String noticeText) {
        String phone = prefs.getUserPhoneNumber();
        boolean hasPhone = phone != null && !phone.isEmpty();

        if (hasPhone) {
            binding.btnPickSimNumber.setVisibility(View.GONE);
            binding.cardPhoneVerified.setVisibility(View.VISIBLE);
            binding.tvSelectedPhoneNumber.setText(phone);
            binding.cardPhoneHintNotice.setVisibility(View.GONE);
            binding.tilManualPhoneFallback.setVisibility(View.GONE);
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
            // Show manual fallback input ONLY when Play Services explicitly reported no SIM MSISDN on device
            binding.tilManualPhoneFallback.setVisibility(simAutoDetectUnavailable ? View.VISIBLE : View.GONE);
        }
    }

    private void handleNextStepClick() {
        if (currentStep == 0) {
            currentStep = 1;
            renderStep();
        } else if (currentStep == 1) {
            if (FirebaseAuth.getInstance().getCurrentUser() == null) {
                Toast.makeText(this, R.string.onboarding_google_required_toast, Toast.LENGTH_SHORT).show();
                triggerInteractiveGoogleSignIn();
                return;
            }
            currentStep = 2;
            renderStep();
        } else if (currentStep == 2) {
            String occ = prefs.getUserOccupation();
            if ("UNSPECIFIED".equals(occ)) {
                Toast.makeText(this, R.string.occupation_required_toast, Toast.LENGTH_SHORT).show();
                return;
            }
            // Strictly mandatory phone number — NEVER allow proceeding without a valid number
            boolean hasPhone = !prefs.getUserPhoneNumber().isEmpty();
            if (!hasPhone) {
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
                    prefs.setUserPhoneNumber(validated, "MANUAL_FALLBACK");
                    renderStep3PhoneState(null);
                } else {
                    renderStep3PhoneState(getString(R.string.phone_hint_dismissed_inline));
                    Toast.makeText(this, R.string.phone_hint_required_toast, Toast.LENGTH_SHORT).show();
                    phoneDismissAutoRetryCount = 0;
                    launchPhoneNumberHint();
                    return;
                }
            }
            prefs.setOutreachConsentGranted(true);
            WeatherRepository.getInstance(this).getFirestore().syncUserProfile(prefs);
            currentStep = 3;
            renderStep();
        }
    }

    private void schedulePhoneNumberHint(long delayMs) {
        cancelPendingPhoneHint();
        pendingPhoneHintRunnable = () -> {
            if (!isFinishing() && !isDestroyed() && currentStep == 2 && prefs.getUserPhoneNumber().isEmpty()) {
                launchPhoneNumberHint();
            }
        };
        uiHandler.postDelayed(pendingPhoneHintRunnable, delayMs);
    }

    private void cancelPendingPhoneHint() {
        if (pendingPhoneHintRunnable != null) {
            uiHandler.removeCallbacks(pendingPhoneHintRunnable);
            pendingPhoneHintRunnable = null;
        }
    }

    private void launchPhoneNumberHint() {
        cancelPendingPhoneHint();
        binding.btnPickSimNumber.setEnabled(false);
        PhoneNumberHintHelper.requestPhoneHint(this, phoneHintLauncher, new PhoneNumberHintHelper.LaunchCallback() {
            @Override
            public void onLaunched() {
                if (isFinishing() || isDestroyed()) return;
                binding.btnPickSimNumber.setEnabled(true);
            }

            @Override
            public void onUnavailable(boolean noSimOrUnsupported, @NonNull String reason) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnPickSimNumber.setEnabled(true);
                // When Play Services reports blank SIM MSISDN (common on newly inserted BD SIMs),
                // unlock the strictly-validated fallback mobile number field — still NEVER bypasses!
                if (noSimOrUnsupported) {
                    simAutoDetectUnavailable = true;
                    renderStep3PhoneState(getString(R.string.phone_no_sim_device_note));
                } else {
                    renderStep3PhoneState(getString(R.string.phone_hint_dismissed_inline));
                    Toast.makeText(OnboardingActivity.this, R.string.phone_hint_required_toast, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void requestLocationPermissionOrFetch() {
        if (isDetectingGps) return;
        if (DeviceLocationHelper.hasLocationPermission(this)) {
            detectGpsAndComplete();
        } else {
            locationPermissionLauncher.launch(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            });
        }
    }

    private void detectGpsAndComplete() {
        isDetectingGps = true;
        binding.btnAllowGps.setEnabled(false);
        binding.layoutGpsLoading.setVisibility(View.VISIBLE);

        DeviceLocationHelper.fetchCurrentLocation(this, prefs.isBengali(),
                new DeviceLocationHelper.Callback() {
                    @Override
                    public void onLocationResolved(@NonNull DeviceLocationHelper.ResolvedLocation loc) {
                        if (isFinishing() || isDestroyed()) return;
                        isDetectingGps = false;
                        prefs.setActiveLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude);
                        WeatherRepository.getInstance(OnboardingActivity.this)
                                .saveLocation(loc.name, loc.adminArea, loc.country, loc.latitude, loc.longitude, true);
                        completeOnboarding();
                    }

                    @Override
                    public void onError(@NonNull String message, boolean locationServicesDisabled) {
                        if (isFinishing() || isDestroyed()) return;
                        isDetectingGps = false;
                        binding.btnAllowGps.setEnabled(true);
                        binding.layoutGpsLoading.setVisibility(View.GONE);
                        if (locationServicesDisabled) {
                            Toast.makeText(OnboardingActivity.this, message, Toast.LENGTH_LONG).show();
                            try {
                                startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS));
                            } catch (Exception ignored) {}
                        } else {
                            prefs.setActiveLocation("Dhaka", "Dhaka Division", "Bangladesh", 23.8103, 90.4125);
                            WeatherRepository.getInstance(OnboardingActivity.this)
                                    .saveLocation("Dhaka", "Dhaka Division", "Bangladesh", 23.8103, 90.4125, true);
                            completeOnboarding();
                        }
                    }
                });
    }

    private void openAppSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.fromParts("package", getPackageName(), null));
            startActivity(intent);
        } catch (Exception ignored) {}
    }

    private void completeOnboarding() {
        prefs.setOnboardingDone(true);
        WeatherRepository repo = WeatherRepository.getInstance(this);
        if (repo.getFirestore().isSignedIn()) {
            repo.getFirestore().syncUserProfile(prefs);
        }
        Intent main = new Intent(this, MainActivity.class);
        AppCheckHelper.forwardDebugTokenExtra(getIntent(), main);
        startActivity(main);
        finish();
    }
}
