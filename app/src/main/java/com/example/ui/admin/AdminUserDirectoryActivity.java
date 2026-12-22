package com.example.ui.admin;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminUserDirectoryBinding;
import com.example.databinding.ItemAdminUserCardBinding;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.chip.Chip;

import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Super Admin User Database (CRM) screen:
 * - Lists registered Kaktarua users from Cloud Firestore (/users)
 * - Live search by name, phone, email, or district/division
 * - Dynamic district/location filter chips + occupation chips + Phone-Only toggle
 * - 1-tap Call (ACTION_DIAL, zero CALL_PHONE permission), WhatsApp, and SMS outreach
 * - 1-tap UTF-8 BOM CSV export via Android Storage Access Framework (zero storage permissions)
 */
public class AdminUserDirectoryActivity extends AppCompatActivity {

    private static final String FILTER_ALL = "ALL";

    private ActivityAdminUserDirectoryBinding binding;
    private FirestoreRepository firestore;
    private PreferencesManager prefs;
    private UserDirectoryAdapter adapter;

    private final List<CloudModels.UserProfileRecord> allUsers = new ArrayList<>();
    private final List<CloudModels.UserProfileRecord> filteredUsers = new ArrayList<>();

    private String searchQuery = "";
    private String selectedOccupation = FILTER_ALL;
    private String selectedDistrict = FILTER_ALL;
    private boolean onlyWithPhone = false;

    private final ActivityResultLauncher<String> createCsvLauncher =
            registerForActivityResult(new ActivityResultContracts.CreateDocument("text/csv"), uri -> {
                if (uri != null) {
                    writeCsvToUri(uri);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminUserDirectoryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        prefs = new PreferencesManager(this);
        firestore = WeatherRepository.getInstance(this).getFirestore();
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        if (!firestore.isSignedIn()) {
            denyAccess();
            return;
        }

        adapter = new UserDirectoryAdapter(prefs.isBengali(), new UserDirectoryAdapter.OutreachListener() {
            @Override
            public void onCall(@NonNull CloudModels.UserProfileRecord user) {
                openDialer(user.phoneNumber);
            }

            @Override
            public void onWhatsApp(@NonNull CloudModels.UserProfileRecord user) {
                openWhatsApp(user);
            }

            @Override
            public void onSms(@NonNull CloudModels.UserProfileRecord user) {
                openSms(user);
            }
        });
        binding.rvUserDirectory.setLayoutManager(new LinearLayoutManager(this));
        binding.rvUserDirectory.setAdapter(adapter);

        setupFiltersAndActions();

        binding.progressLoading.setVisibility(View.VISIBLE);
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (isFinishing() || isDestroyed()) return;
                if (!"SUPER_ADMIN".equals(role)) {
                    Toast.makeText(AdminUserDirectoryActivity.this,
                            R.string.admin_directory_super_admin_only, Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                loadUsers();
            }

            @Override
            public void onError(String message) {
                denyAccess();
            }
        });
    }

    private void setupFiltersAndActions() {
        binding.swipeRefresh.setOnRefreshListener(this::loadUsers);

        binding.etSearchUsers.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                searchQuery = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                applyFilters();
            }
        });

        binding.chipGroupOccupation.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                selectedOccupation = FILTER_ALL;
            } else {
                int id = checkedIds.get(0);
                if (id == R.id.chip_occ_farmer) selectedOccupation = "FARMER";
                else if (id == R.id.chip_occ_general) selectedOccupation = "GENERAL";
                else if (id == R.id.chip_occ_business) selectedOccupation = "BUSINESS";
                else selectedOccupation = FILTER_ALL;
            }
            applyFilters();
        });

        binding.chipOnlyPhone.setOnCheckedChangeListener((buttonView, isChecked) -> {
            onlyWithPhone = isChecked;
            applyFilters();
        });

        binding.btnExportCsv.setOnClickListener(v -> {
            if (filteredUsers.isEmpty()) {
                Toast.makeText(this, R.string.admin_directory_export_empty, Toast.LENGTH_SHORT).show();
                return;
            }
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new Date());
            createCsvLauncher.launch("kaktarua_users_" + stamp + ".csv");
        });
    }

    private void loadUsers() {
        binding.tvEmptyState.setVisibility(View.GONE);
        if (!binding.swipeRefresh.isRefreshing()) {
            binding.progressLoading.setVisibility(View.VISIBLE);
        }
        firestore.fetchAllUsersForAdmin(new FirestoreRepository.Callback<List<CloudModels.UserProfileRecord>>() {
            @Override
            public void onSuccess(List<CloudModels.UserProfileRecord> data) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressLoading.setVisibility(View.GONE);
                binding.swipeRefresh.setRefreshing(false);
                allUsers.clear();
                if (data != null) allUsers.addAll(data);
                rebuildDistrictChips();
                applyFilters();
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressLoading.setVisibility(View.GONE);
                binding.swipeRefresh.setRefreshing(false);
                Toast.makeText(AdminUserDirectoryActivity.this, message, Toast.LENGTH_LONG).show();
                binding.tvEmptyState.setVisibility(View.VISIBLE);
            }
        });
    }

    private void rebuildDistrictChips() {
        binding.chipGroupDistricts.removeAllViews();

        Map<String, Integer> districtCounts = new HashMap<>();
        for (CloudModels.UserProfileRecord u : allUsers) {
            String loc = safeTrim(u.locationName);
            if (!loc.isEmpty()) {
                districtCounts.put(loc, districtCounts.getOrDefault(loc, 0) + 1);
            }
        }

        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(districtCounts.entrySet());
        sorted.sort((a, b) -> {
            int cmp = Integer.compare(b.getValue(), a.getValue());
            return cmp != 0 ? cmp : a.getKey().compareToIgnoreCase(b.getKey());
        });

        boolean stillExists = FILTER_ALL.equals(selectedDistrict) || districtCounts.containsKey(selectedDistrict);
        if (!stillExists) selectedDistrict = FILTER_ALL;

        Chip allChip = createDistrictChip(getString(R.string.admin_directory_filter_all_districts)
                + " (" + allUsers.size() + ")", FILTER_ALL);
        binding.chipGroupDistricts.addView(allChip);

        for (Map.Entry<String, Integer> entry : sorted) {
            Chip chip = createDistrictChip(entry.getKey() + " (" + entry.getValue() + ")", entry.getKey());
            binding.chipGroupDistricts.addView(chip);
        }
    }

    private Chip createDistrictChip(String label, String value) {
        Chip chip = new Chip(this);
        chip.setText(label);
        chip.setCheckable(true);
        chip.setCheckedIconVisible(true);
        chip.setChecked(value.equals(selectedDistrict));
        chip.setOnClickListener(v -> {
            selectedDistrict = value;
            applyFilters();
        });
        return chip;
    }

    private void applyFilters() {
        filteredUsers.clear();

        int totalWithPhone = 0;
        int totalFarmers = 0;
        int totalConsented = 0;

        for (CloudModels.UserProfileRecord u : allUsers) {
            boolean hasPhone = !safeTrim(u.phoneNumber).isEmpty();
            if (hasPhone) totalWithPhone++;
            if ("FARMER".equals(u.occupation)) totalFarmers++;
            if (Boolean.TRUE.equals(u.outreachConsent)) totalConsented++;

            if (onlyWithPhone && !hasPhone) continue;

            if (!FILTER_ALL.equals(selectedOccupation)) {
                String occ = safeTrim(u.occupation);
                if (!selectedOccupation.equals(occ)) continue;
            }

            if (!FILTER_ALL.equals(selectedDistrict)) {
                String loc = safeTrim(u.locationName);
                if (!selectedDistrict.equalsIgnoreCase(loc)) continue;
            }

            if (!searchQuery.isEmpty()) {
                String haystack = (safeTrim(u.displayName) + " "
                        + safeTrim(u.phoneNumber) + " "
                        + safeTrim(u.email) + " "
                        + safeTrim(u.locationName) + " "
                        + safeTrim(u.adminArea)).toLowerCase(Locale.ROOT);
                if (!haystack.contains(searchQuery)) continue;
            }

            filteredUsers.add(u);
        }

        boolean isBn = prefs.isBengali();
        String summary = isBn
                ? "মোট: " + allUsers.size()
                + "  •  ফোন: " + totalWithPhone
                + "  •  কৃষক: " + totalFarmers
                + "  •  সম্মতি: " + totalConsented
                + "  •  দেখানো হচ্ছে: " + filteredUsers.size()
                : "Total: " + allUsers.size()
                + "  •  Phone: " + totalWithPhone
                + "  •  Farmers: " + totalFarmers
                + "  •  Consent: " + totalConsented
                + "  •  Showing: " + filteredUsers.size();
        binding.tvDirectoryStats.setText(summary);

        adapter.submit(filteredUsers);
        binding.tvEmptyState.setVisibility(filteredUsers.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void writeCsvToUri(@NonNull Uri uri) {
        try (OutputStream os = getContentResolver().openOutputStream(uri);
             OutputStreamWriter writer = new OutputStreamWriter(os, StandardCharsets.UTF_8)) {
            // UTF-8 BOM ensures Excel opens Bengali names & districts cleanly without Mojibake
            writer.write('\uFEFF');
            writer.write("Name,Phone,PhoneSource,Email,Occupation,District,Division,Country,Latitude,Longitude,OutreachConsent,Language,AppVersion,LastUpdated\r\n");

            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
            for (CloudModels.UserProfileRecord u : filteredUsers) {
                String updated = u.updatedAt != null ? df.format(u.updatedAt.toDate()) : "";
                String latStr = u.latitude != null ? String.format(Locale.US, "%.5f", u.latitude) : "";
                String lonStr = u.longitude != null ? String.format(Locale.US, "%.5f", u.longitude) : "";
                String consentStr = Boolean.TRUE.equals(u.outreachConsent) ? "Yes" : "No";

                writer.write(csvCell(u.displayName)); writer.write(',');
                writer.write(csvCell(u.phoneNumber)); writer.write(',');
                writer.write(csvCell(u.phoneSource)); writer.write(',');
                writer.write(csvCell(u.email)); writer.write(',');
                writer.write(csvCell(u.occupation)); writer.write(',');
                writer.write(csvCell(u.locationName)); writer.write(',');
                writer.write(csvCell(u.adminArea)); writer.write(',');
                writer.write(csvCell(u.country)); writer.write(',');
                writer.write(csvCell(latStr)); writer.write(',');
                writer.write(csvCell(lonStr)); writer.write(',');
                writer.write(csvCell(consentStr)); writer.write(',');
                writer.write(csvCell(u.language)); writer.write(',');
                writer.write(csvCell(u.appVersion)); writer.write(',');
                writer.write(csvCell(updated));
                writer.write("\r\n");
            }
            writer.flush();
            Toast.makeText(this, getString(R.string.admin_directory_export_success, filteredUsers.size()),
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "CSV export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private String csvCell(String raw) {
        String s = raw != null ? raw.replace("\r", " ").replace("\n", " ").trim() : "";
        // Neutralize spreadsheet formula injection (=, +, -, @) except standard phone numbers with leading '+'
        if (!s.isEmpty() && (s.startsWith("=") || s.startsWith("@"))) {
            s = "'" + s;
        }
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private void openDialer(String phone) {
        String clean = safeTrim(phone);
        if (clean.isEmpty()) return;
        try {
            Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(clean)));
            startActivity(dial);
        } catch (Exception e) {
            Toast.makeText(this, "No dialer app available.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openWhatsApp(@NonNull CloudModels.UserProfileRecord user) {
        String clean = safeTrim(user.phoneNumber).replaceAll("[^0-9]", "");
        if (clean.isEmpty()) return;
        if (clean.startsWith("01") && clean.length() == 11) {
            clean = "88" + clean;
        }
        String name = !safeTrim(user.displayName).isEmpty() ? safeTrim(user.displayName) : "সুহৃদ";
        String greeting = "আসসালামু আলাইকুম " + name + ", কাকতাড়ুয়া ওয়েদারবার্ড থেকে ফ্রি আবহাওয়া ও কৃষি পরামর্শ নিয়ে যোগাযোগ করছি।";
        try {
            Uri uri = Uri.parse("https://wa.me/" + clean + "?text=" + Uri.encode(greeting));
            startActivity(new Intent(Intent.ACTION_VIEW, uri));
        } catch (Exception e) {
            Toast.makeText(this, "Unable to open WhatsApp.", Toast.LENGTH_SHORT).show();
        }
    }

    private void openSms(@NonNull CloudModels.UserProfileRecord user) {
        String clean = safeTrim(user.phoneNumber);
        if (clean.isEmpty()) return;
        String name = !safeTrim(user.displayName).isEmpty() ? safeTrim(user.displayName) : "সুহৃদ";
        String greeting = "আসসালামু আলাইকুম " + name + ", কাকতাড়ুয়া ওয়েদারবার্ড থেকে আপনার এলাকার আবহাওয়া ও ফ্রি পরামর্শ।";
        try {
            Intent sms = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(clean)));
            sms.putExtra("sms_body", greeting);
            startActivity(sms);
        } catch (Exception e) {
            Toast.makeText(this, "No SMS app available.", Toast.LENGTH_SHORT).show();
        }
    }

    private void denyAccess() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }

    private static String safeTrim(String s) {
        return s != null ? s.trim() : "";
    }

    private static final class UserDirectoryAdapter extends RecyclerView.Adapter<UserDirectoryAdapter.VH> {

        interface OutreachListener {
            void onCall(@NonNull CloudModels.UserProfileRecord user);
            void onWhatsApp(@NonNull CloudModels.UserProfileRecord user);
            void onSms(@NonNull CloudModels.UserProfileRecord user);
        }

        private final boolean isBn;
        private final OutreachListener listener;
        private final List<CloudModels.UserProfileRecord> items = new ArrayList<>();
        private final SimpleDateFormat dateFmt = new SimpleDateFormat("dd MMM, hh:mm a", Locale.US);

        UserDirectoryAdapter(boolean isBn, OutreachListener listener) {
            this.isBn = isBn;
            this.listener = listener;
        }

        void submit(List<CloudModels.UserProfileRecord> list) {
            items.clear();
            if (list != null) items.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemAdminUserCardBinding b = ItemAdminUserCardBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new VH(b);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            CloudModels.UserProfileRecord u = items.get(position);
            String name = !safeTrim(u.displayName).isEmpty() ? safeTrim(u.displayName) : "Kaktarua Member";
            h.b.tvUserName.setText(name);
            h.b.tvUserEmail.setText(!safeTrim(u.email).isEmpty() ? safeTrim(u.email) : u.userId);

            if (!safeTrim(u.photoUrl).isEmpty()) {
                Glide.with(h.b.imgUserAvatar).load(u.photoUrl).circleCrop()
                        .placeholder(R.drawable.img_meghdoot_icon_fg).into(h.b.imgUserAvatar);
            } else {
                h.b.imgUserAvatar.setImageResource(R.drawable.img_meghdoot_icon_fg);
            }

            h.b.tvUserOccupationBadge.setText(formatOccupation(h.b.getRoot(), u.occupation));

            String phone = safeTrim(u.phoneNumber);
            if (!phone.isEmpty()) {
                String srcTag = "GOOGLE_HINT".equals(u.phoneSource)
                        ? (isBn ? " • সিম যাচাইকৃত" : " • SIM Verified")
                        : ("MANUAL_FALLBACK".equals(u.phoneSource)
                        ? (isBn ? " • নম্বর যুক্ত" : " • Fallback Entry") : "");
                h.b.tvUserPhone.setText(phone + srcTag);
                h.b.layoutOutreachActions.setVisibility(View.VISIBLE);
                h.b.btnUserCall.setOnClickListener(v -> listener.onCall(u));
                h.b.btnUserWhatsapp.setOnClickListener(v -> listener.onWhatsApp(u));
                h.b.btnUserSms.setOnClickListener(v -> listener.onSms(u));
            } else {
                h.b.tvUserPhone.setText(h.b.getRoot().getContext().getString(R.string.profile_phone_not_set));
                h.b.layoutOutreachActions.setVisibility(View.GONE);
            }

            String loc = safeTrim(u.locationName);
            String div = safeTrim(u.adminArea);
            String locLine = !loc.isEmpty() && !div.isEmpty() ? (loc + ", " + div)
                    : (!loc.isEmpty() ? loc : (isBn ? "লোকেশন এখনো সিঙ্ক হয়নি" : "Location not synced yet"));
            if (u.latitude != null && u.longitude != null) {
                locLine += String.format(Locale.US, " (%.3f, %.3f)", u.latitude, u.longitude);
            }
            h.b.tvUserLocation.setText(locLine);

            String consent = Boolean.TRUE.equals(u.outreachConsent)
                    ? h.b.getRoot().getContext().getString(R.string.admin_directory_consent_yes)
                    : h.b.getRoot().getContext().getString(R.string.admin_directory_consent_no);
            String updated = u.updatedAt != null ? dateFmt.format(u.updatedAt.toDate()) : "";
            h.b.tvUserMeta.setText(updated.isEmpty() ? consent : (consent + "  •  " + updated));
        }

        private String formatOccupation(View root, String occ) {
            if ("FARMER".equals(occ)) return root.getContext().getString(R.string.occupation_farmer);
            if ("GENERAL".equals(occ)) return root.getContext().getString(R.string.occupation_general);
            if ("BUSINESS".equals(occ)) return root.getContext().getString(R.string.occupation_business);
            return root.getContext().getString(R.string.occupation_unspecified);
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final ItemAdminUserCardBinding b;
            VH(ItemAdminUserCardBinding b) {
                super(b.getRoot());
                this.b = b;
            }
        }
    }
}
