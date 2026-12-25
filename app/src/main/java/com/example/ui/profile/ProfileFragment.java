package com.example.ui.profile;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.lifecycle.ViewModelProvider;

import com.bumptech.glide.Glide;
import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.firebase.GoogleAuthHelper;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.FragmentProfileBinding;
import com.example.notifications.FcmTopicManager;
import com.example.ui.admin.AdminDashboardActivity;
import com.example.ui.common.FeedbackDialogHelper;
import com.example.ui.location.SavedLocationsActivity;
import com.example.ui.settings.AboutActivity;
import com.example.ui.settings.LegalInfoActivity;
import com.example.ui.settings.SettingsActivity;
import com.example.util.WeatherShareHelper;
import com.example.viewmodel.MainWeatherViewModel;
import com.example.widget.KaktaruaWeatherWidgetProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;

public class ProfileFragment extends Fragment {

    private FragmentProfileBinding binding;
    private MainWeatherViewModel viewModel;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentProfileBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        viewModel = new ViewModelProvider(requireActivity()).get(MainWeatherViewModel.class);
        PreferencesManager prefs = viewModel.getPrefs();

        renderAccountState();
        updateDynamicSubtitles(prefs);

        // Instant language switch with accurate active button state
        binding.toggleLanguage.check(prefs.isBengali() ? R.id.btn_profile_lang_bn : R.id.btn_profile_lang_en);
        binding.toggleLanguage.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            String selectedLang = (checkedId == R.id.btn_profile_lang_en) ? "en" : "bn";
            if (!selectedLang.equals(prefs.getLanguage())) {
                prefs.setLanguage(selectedLang);
                FcmTopicManager.syncSubscriptions(requireContext());
                KaktaruaWeatherWidgetProvider.requestAsyncRefresh(requireContext());
                viewModel.refreshAll();
            }
        });

        // Theme selector
        String mode = prefs.getThemeMode();
        if ("light".equals(mode)) binding.toggleTheme.check(R.id.btn_theme_light);
        else if ("dark".equals(mode)) binding.toggleTheme.check(R.id.btn_theme_dark);
        else binding.toggleTheme.check(R.id.btn_theme_system);

        binding.toggleTheme.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.btn_theme_light) prefs.setThemeMode("light");
            else if (checkedId == R.id.btn_theme_dark) prefs.setThemeMode("dark");
            else prefs.setThemeMode("system");
        });

        binding.btnGoogleSignIn.setOnClickListener(v -> {
            binding.btnGoogleSignIn.setEnabled(false);
            GoogleAuthHelper.signInInteractive(requireActivity(), new GoogleAuthHelper.AuthCallback() {
                @Override
                public void onSuccess(FirebaseUser user) {
                    if (binding == null || !isAdded()) return;
                    binding.btnGoogleSignIn.setEnabled(true);
                    renderAccountState();
                    viewModel.refreshCloudDataIfSignedIn();
                    String name = user.getDisplayName() != null ? user.getDisplayName() : "";
                    Toast.makeText(requireContext(),
                            prefs.isBengali() ? "সাইন ইন সম্পন্ন: " + name : "Signed in as " + name,
                            Toast.LENGTH_SHORT).show();
                }

                @Override
                public void onCancelled() {
                    if (binding == null || !isAdded()) return;
                    binding.btnGoogleSignIn.setEnabled(true);
                }

                @Override
                public void onError(String message) {
                    if (binding == null || !isAdded()) return;
                    binding.btnGoogleSignIn.setEnabled(true);
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                }
            });
        });

        binding.btnSignOut.setOnClickListener(v -> GoogleAuthHelper.signOut(requireContext(), () -> {
            if (binding == null || !isAdded()) return;
            renderAccountState();
            viewModel.refreshCloudDataIfSignedIn();
            Toast.makeText(requireContext(),
                    prefs.isBengali() ? "সাইন আউট সম্পন্ন" : "Signed out",
                    Toast.LENGTH_SHORT).show();
        }));

        binding.btnDeleteAccount.setOnClickListener(v -> confirmAccountDeletion(prefs));

        binding.cardShareAppInvite.setOnClickListener(v ->
                WeatherShareHelper.shareAppInvite(requireContext(), prefs.isBengali()));

        binding.cardAdminEntry.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), AdminDashboardActivity.class)));

        binding.btnSavedLocations.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), SavedLocationsActivity.class)));

        binding.btnOpenSettings.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), SettingsActivity.class)));

        binding.btnOpenAbout.setOnClickListener(v ->
                startActivity(new Intent(requireContext(), AboutActivity.class)));

        binding.btnSendFeedback.setOnClickListener(v ->
                FeedbackDialogHelper.show(requireContext()));

        binding.btnPrivacyTerms.setOnClickListener(v -> {
            Intent legal = new Intent(requireContext(), LegalInfoActivity.class);
            legal.putExtra(LegalInfoActivity.EXTRA_TAB, LegalInfoActivity.TAB_PRIVACY);
            startActivity(legal);
        });

        viewModel.getUserRole().observe(getViewLifecycleOwner(), role -> {
            if (binding == null) return;
            boolean signedIn = FirebaseAuth.getInstance().getCurrentUser() != null;
            if (signedIn && role != null) {
                binding.tvProfileRoleBadge.setVisibility(View.VISIBLE);
                binding.tvProfileRoleBadge.setText(role);
            } else {
                binding.tvProfileRoleBadge.setVisibility(View.GONE);
            }
            binding.cardAdminEntry.setVisibility(signedIn && FirestoreRepository.canAccessAdminPanel(role)
                    ? View.VISIBLE : View.GONE);
        });
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        if (!hidden && binding != null && viewModel != null) {
            renderAccountState();
            updateDynamicSubtitles(viewModel.getPrefs());
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (binding != null && viewModel != null) {
            PreferencesManager prefs = viewModel.getPrefs();
            int expectedLangBtn = prefs.isBengali() ? R.id.btn_profile_lang_bn : R.id.btn_profile_lang_en;
            if (binding.toggleLanguage.getCheckedButtonId() != expectedLangBtn) {
                binding.toggleLanguage.check(expectedLangBtn);
            }
            renderAccountState();
            updateDynamicSubtitles(prefs);
        }
    }

    private void updateDynamicSubtitles(@NonNull PreferencesManager prefs) {
        String loc = prefs.getActiveLocationName();
        if (loc != null && !loc.isEmpty()) {
            binding.tvSavedLocationsSub.setText(prefs.isBengali()
                    ? "বর্তমান স্থান: " + loc + " • স্থান যোগ বা পরিবর্তন করুন"
                    : "Active: " + loc + " • Manage pinned cities");
        }
        binding.tvProfileFooterVersion.setText(R.string.brand_powered_by);
    }

    private void renderAccountState() {
        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user != null) {
            binding.tvProfileName.setText(user.getDisplayName() != null && !user.getDisplayName().isEmpty()
                    ? user.getDisplayName() : "Kaktarua WeatherBird Member");
            binding.tvProfileEmail.setText(user.getEmail() != null ? user.getEmail() : user.getUid());
            binding.btnGoogleSignIn.setVisibility(View.GONE);
            binding.btnSignOut.setVisibility(View.VISIBLE);
            binding.btnDeleteAccount.setVisibility(View.VISIBLE);
            if (user.getPhotoUrl() != null) {
                Glide.with(this).load(user.getPhotoUrl()).circleCrop().placeholder(R.drawable.img_meghdoot_icon_fg)
                        .into(binding.imgProfileAvatar);
            } else {
                binding.imgProfileAvatar.setImageResource(R.drawable.img_meghdoot_icon_fg);
            }
        } else {
            binding.tvProfileName.setText(R.string.guest_mode);
            binding.tvProfileEmail.setText(R.string.guest_mode_desc);
            binding.tvProfileRoleBadge.setVisibility(View.GONE);
            binding.btnGoogleSignIn.setVisibility(View.VISIBLE);
            binding.btnSignOut.setVisibility(View.GONE);
            binding.btnDeleteAccount.setVisibility(View.GONE);
            binding.cardAdminEntry.setVisibility(View.GONE);
            binding.imgProfileAvatar.setImageResource(R.drawable.img_meghdoot_icon_fg);
        }
    }

    private void confirmAccountDeletion(@NonNull PreferencesManager prefs) {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setIcon(R.drawable.ic_delete)
                .setTitle(R.string.delete_account_confirm_title)
                .setMessage(R.string.delete_account_confirm_msg)
                .setNegativeButton(R.string.btn_cancel, null)
                .setPositiveButton(R.string.delete_account_confirm_action, (d, which) -> executeAccountDeletion(prefs))
                .show();
    }

    private void executeAccountDeletion(@NonNull PreferencesManager prefs) {
        if (binding == null || !isAdded()) return;
        binding.btnDeleteAccount.setEnabled(false);
        binding.btnSignOut.setEnabled(false);

        new FirestoreRepository(requireContext()).deleteCurrentUserAccount(requireContext(), new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void result) {
                if (!isAdded()) return;
                GoogleAuthHelper.signOut(requireContext(), () -> {
                    if (binding == null || !isAdded()) return;
                    binding.btnDeleteAccount.setEnabled(true);
                    binding.btnSignOut.setEnabled(true);
                    renderAccountState();
                    viewModel.refreshCloudDataIfSignedIn();
                    Toast.makeText(requireContext(), R.string.delete_account_success, Toast.LENGTH_LONG).show();
                });
            }

            @Override
            public void onError(String message) {
                if (binding == null || !isAdded()) return;
                binding.btnDeleteAccount.setEnabled(true);
                binding.btnSignOut.setEnabled(true);
                if ("RECENT_LOGIN_REQUIRED".equals(message)) {
                    Toast.makeText(requireContext(), R.string.delete_account_reauth_msg, Toast.LENGTH_LONG).show();
                    GoogleAuthHelper.signInInteractive(requireActivity(), new GoogleAuthHelper.AuthCallback() {
                        @Override
                        public void onSuccess(FirebaseUser user) {
                            if (isAdded()) {
                                Toast.makeText(requireContext(), R.string.delete_account_reauth_ready, Toast.LENGTH_LONG).show();
                            }
                        }

                        @Override public void onCancelled() {}
                        @Override public void onError(String err) {}
                    });
                } else {
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
