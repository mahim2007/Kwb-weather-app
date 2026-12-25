package com.example.ui.settings;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.databinding.ActivityLegalInfoBinding;
import com.example.ui.common.UiInsetsHelper;

/**
 * Bilingual Privacy Policy & Terms of Service screen for Kaktarua WeatherBird.
 * Ensures transparency & full compliance with Google Play and user privacy standards.
 */
public class LegalInfoActivity extends AppCompatActivity {

    public static final String EXTRA_TAB = "extra_legal_tab";
    public static final String TAB_PRIVACY = "privacy";
    public static final String TAB_TERMS = "terms";

    private ActivityLegalInfoBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityLegalInfoBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        binding.toggleLegalTab.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            if (checkedId == R.id.btn_tab_terms) {
                showTerms();
            } else {
                showPrivacy();
            }
        });

        String initial = getIntent() != null ? getIntent().getStringExtra(EXTRA_TAB) : TAB_PRIVACY;
        if (TAB_TERMS.equals(initial)) {
            binding.toggleLegalTab.check(R.id.btn_tab_terms);
            showTerms();
        } else {
            binding.toggleLegalTab.check(R.id.btn_tab_privacy);
            showPrivacy();
        }

        binding.btnContactKaktarua.setOnClickListener(v -> {
            Intent mail = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:info@kaktarua.org"));
            mail.putExtra(Intent.EXTRA_SUBJECT, "Kaktarua WeatherBird Privacy / Support Inquiry");
            try {
                startActivity(Intent.createChooser(mail, getString(R.string.legal_contact_btn)));
            } catch (Exception e) {
                Toast.makeText(this, "info@kaktarua.org", Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showPrivacy() {
        binding.tvLegalHeading.setText(R.string.legal_tab_privacy);
        binding.tvLegalBody.setText(R.string.legal_privacy_body);
    }

    private void showTerms() {
        binding.tvLegalHeading.setText(R.string.legal_tab_terms);
        binding.tvLegalBody.setText(R.string.legal_terms_body);
    }
}
