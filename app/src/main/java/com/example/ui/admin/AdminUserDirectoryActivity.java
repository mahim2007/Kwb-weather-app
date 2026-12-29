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
import com.example.util.BangladeshDistrictNormalizer;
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
 * - Normalizes district variations & homonymous upazilas (e.g., Pirganj in Thakurgaon vs Rangpur)
 *   into Bangladesh's canonical 64 districts
 * - Live search by name, phone, email, upazila/area, or canonical district/division
 * - Clean UTF-8 BOM CSV export formatted safely for Excel & Google Sheets (zero formula/scientific notation bugs)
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
                if (!isFinishing() && !isDestroyed()) denyAccess();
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

    private static BangladeshDistrictNormalizer.NormalizedLocation normalizeUserLocation(
            @NonNull CloudModels.UserProfileRecord u) {
        return BangladeshDistrictNormalizer.resolve(
                u.locationName, u.adminArea, u.latitude, u.longitude);
    }

    private void rebuildDistrictChips() {
        binding.chipGroupDistricts.removeAllViews();

        Map<String, Integer> districtCounts = new HashMap<>();
        Map<String, String> districtLabelBn = new HashMap<>();
        for (CloudModels.UserProfileRecord u : allUsers) {
            BangladeshDistrictNormalizer.NormalizedLocation norm = normalizeUserLocation(u);
            if (!norm.districtEn.isEmpty()) {
                districtCounts.put(norm.districtEn, districtCounts.getOrDefault(norm.districtEn, 0) + 1);
                if (!norm.districtBn.isEmpty()) {
                    districtLabelBn.put(norm.districtEn, norm.districtBn);
                }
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

        boolean isBn = prefs.isBengali();
        for (Map.Entry<String, Integer> entry : sorted) {
            String keyEn = entry.getKey();
            String display = (isBn && districtLabelBn.containsKey(keyEn))
                    ? districtLabelBn.get(keyEn) : keyEn;
            Chip chip = createDistrictChip(display + " (" + entry.getValue() + ")", keyEn);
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

            BangladeshDistrictNormalizer.NormalizedLocation norm = normalizeUserLocation(u);

            if (!FILTER_ALL.equals(selectedDistrict)) {
                if (!selectedDistrict.equalsIgnoreCase(norm.districtEn)) continue;
            }

            if (!searchQuery.isEmpty()) {
                String haystack = (safeTrim(u.displayName) + " "
                        + safeTrim(u.phoneNumber) + " "
                        + safeTrim(u.email) + " "
                        + safeTrim(u.locationName) + " "
                        + safeTrim(u.adminArea) + " "
                        + norm.districtEn + " "
                        + norm.districtBn + " "
                        + norm.areaName + " "
                        + norm.divisionEn + " "
                        + norm.divisionBn).toLowerCase(Locale.ROOT);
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
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null) {
                Toast.makeText(this, "CSV export failed: cannot open file.", Toast.LENGTH_LONG).show();
                return;
            }
            // Write exact UTF-8 BOM raw bytes so Excel & Google Sheets open Bengali text cleanly without mojibake
            os.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
            try (OutputStreamWriter writer = new OutputStreamWriter(os, StandardCharsets.UTF_8)) {
                writer.write("Name,Phone,PhoneStatus,Email,Occupation,District,Area,Division,Country,OutreachConsent,Language,AppVersion,RegisteredAt\r\n");

                SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
                for (CloudModels.UserProfileRecord u : filteredUsers) {
                    BangladeshDistrictNormalizer.NormalizedLocation norm = normalizeUserLocation(u);
                    com.google.firebase.Timestamp regTs = u.createdAt != null ? u.createdAt : u.updatedAt;
                    String updated = regTs != null ? df.format(regTs.toDate()) : "";
                    String consentStr = Boolean.TRUE.equals(u.outreachConsent) ? "Yes" : "No";
                    String cleanPhone = formatExcelSafePhone(u.phoneNumber);
                    String phoneStatus = formatPhoneStatusCsv(u.phoneNumber, u.phoneSource);
                    String occCsv = formatOccupationCsv(u.occupation);
                    String langCsv = "en".equalsIgnoreCase(u.language) ? "English" : "Bangla";
                    String countryCsv = !safeTrim(u.country).isEmpty() ? safeTrim(u.country) : "Bangladesh";

                    writer.write(csvCell(u.displayName)); writer.write(',');
                    writer.write(csvCell(cleanPhone)); writer.write(',');
                    writer.write(csvCell(phoneStatus)); writer.write(',');
                    writer.write(csvCell(u.email)); writer.write(',');
                    writer.write(csvCell(occCsv)); writer.write(',');
                    writer.write(csvCell(norm.districtEn)); writer.write(',');
                    writer.write(csvCell(norm.areaName)); writer.write(',');
                    writer.write(csvCell(norm.divisionEn)); writer.write(',');
                    writer.write(csvCell(countryCsv)); writer.write(',');
                    writer.write(csvCell(consentStr)); writer.write(',');
                    writer.write(csvCell(langCsv)); writer.write(',');
                    writer.write(csvCell(u.appVersion)); writer.write(',');
                    writer.write(csvCell(updated));
                    writer.write("\r\n");
                }
                writer.flush();
            }
            Toast.makeText(this, getString(R.string.admin_directory_export_success, filteredUsers.size()),
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "CSV export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Formats phone numbers without a leading '+' and with clean spacing/hyphen so Excel
     * renders them as plain text (never turning +88017... into 8.8017E+12 or #NAME?).
     */
    private static String formatExcelSafePhone(String raw) {
        String trimmed = safeTrim(raw);
        if (trimmed.isEmpty()) return "";
        String digits = trimmed.replaceAll("[^0-9]", "");
        if (digits.startsWith("01") && digits.length() == 11) {
            return "880 " + digits.substring(1, 5) + "-" + digits.substring(5);
        }
        if (digits.startsWith("8801") && digits.length() == 13) {
            return "880 " + digits.substring(3, 7) + "-" + digits.substring(7);
        }
        if (!digits.isEmpty() && digits.length() >= 8) {
            return digits.substring(0, 3) + " " + digits.substring(3);
        }
        return trimmed.replace("+", "");
    }

    private static String formatPhoneStatusCsv(String phone, String source) {
        if (safeTrim(phone).isEmpty()) return "Not Provided";
        if ("GOOGLE_HINT".equals(source)) return "Verified (SIM)";
        if ("MANUAL_FALLBACK".equals(source)) return "Manual Entry";
        return "Provided";
    }

    private static String formatOccupationCsv(String occ) {
        if ("FARMER".equals(occ)) return "Farmer";
        if ("BUSINESS".equals(occ)) return "Business";
        if ("GENERAL".equals(occ)) return "General";
        return "Not Specified";
    }

    private String csvCell(String raw) {
        String s = raw != null ? raw.replace("\r", " ").replace("\n", " ").trim() : "";
        // Neutralize CSV formula injection (=, +, -, @) for safe opening in Excel/Sheets
        if (!s.isEmpty() && (s.startsWith("=") || s.startsWith("+") || s.startsWith("-") || s.startsWith("@"))) {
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
                        .placeholder(R.drawable.img_kaktarua_icon_fg).into(h.b.imgUserAvatar);
            } else {
                h.b.imgUserAvatar.setImageResource(R.drawable.img_kaktarua_icon_fg);
            }

            h.b.tvUserOccupationBadge.setText(formatOccupation(h.b.getRoot(), u.occupation));

            String phone = safeTrim(u.phoneNumber);
            if (!phone.isEmpty()) {
                String srcTag = "GOOGLE_HINT".equals(u.phoneSource)
                        ? (isBn ? " • সিম যাচাইকৃত" : " • SIM Verified")
                        : ("MANUAL_FALLBACK".equals(u.phoneSource)
                        ? (isBn ? " • নম্বর যুক্ত" : " • Manual Entry") : "");
                h.b.tvUserPhone.setText(phone + srcTag);
                h.b.layoutOutreachActions.setVisibility(View.VISIBLE);
                h.b.btnUserCall.setOnClickListener(v -> listener.onCall(u));
                h.b.btnUserWhatsapp.setOnClickListener(v -> listener.onWhatsApp(u));
                h.b.btnUserSms.setOnClickListener(v -> listener.onSms(u));
            } else {
                h.b.tvUserPhone.setText(h.b.getRoot().getContext().getString(R.string.profile_phone_not_set));
                h.b.layoutOutreachActions.setVisibility(View.GONE);
            }

            BangladeshDistrictNormalizer.NormalizedLocation norm = normalizeUserLocation(u);
            String districtDisplay = isBn && !norm.districtBn.isEmpty() ? norm.districtBn : norm.districtEn;
            String divDisplay = isBn && !norm.divisionBn.isEmpty() ? norm.divisionBn : norm.divisionEn;
            String locLine;
            if (!districtDisplay.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                if (!norm.areaName.isEmpty()) {
                    sb.append(norm.areaName).append(", ");
                }
                sb.append(districtDisplay);
                if (!divDisplay.isEmpty()) {
                    sb.append(" • ").append(divDisplay);
                }
                locLine = sb.toString();
            } else {
                locLine = isBn ? "লোকেশন এখনো সিঙ্ক হয়নি" : "Location not synced yet";
            }
            if (u.latitude != null && u.longitude != null) {
                locLine += String.format(Locale.US, " (%.3f, %.3f)", u.latitude, u.longitude);
            }
            h.b.tvUserLocation.setText(locLine);

            String consent = Boolean.TRUE.equals(u.outreachConsent)
                    ? h.b.getRoot().getContext().getString(R.string.admin_directory_consent_yes)
                    : h.b.getRoot().getContext().getString(R.string.admin_directory_consent_no);
            com.google.firebase.Timestamp regTs = u.createdAt != null ? u.createdAt : u.updatedAt;
            String registered = regTs != null ? dateFmt.format(regTs.toDate()) : "";
            h.b.tvUserMeta.setText(registered.isEmpty() ? consent : (consent + "  •  " + registered));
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
