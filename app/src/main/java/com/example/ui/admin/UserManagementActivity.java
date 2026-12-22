package com.example.ui.admin;

import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.R;
import com.example.data.firebase.FirestoreRepository;
import com.example.data.model.CloudModels;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityAdminUsersBinding;
import com.example.ui.common.UiInsetsHelper;
import com.example.ui.common.WeatherAdapters;

import java.util.ArrayList;
import java.util.List;

/**
 * Super Admin User Role Management screen.
 * Allows assigning METEOROLOGIST, ADMIN, WEATHER_OBSERVER, or USER roles.
 */
public class UserManagementActivity extends AppCompatActivity {

    private static final String[] ROLES = {"METEOROLOGIST", "ADMIN", "WEATHER_OBSERVER", "USER", "SUPER_ADMIN"};

    private ActivityAdminUsersBinding binding;
    private FirestoreRepository firestore;
    private WeatherAdapters.SimpleCardAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAdminUsersBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        firestore = WeatherRepository.getInstance(this).getFirestore();

        if (!firestore.isSignedIn()) { deny(); return; }
        firestore.fetchUserRole(new FirestoreRepository.Callback<String>() {
            @Override
            public void onSuccess(String role) {
                if (!"SUPER_ADMIN".equals(role)) {
                    Toast.makeText(UserManagementActivity.this, "Super Admin access required for role assignments.", Toast.LENGTH_LONG).show();
                    finish();
                    return;
                }
                loadRoles();
            }
            @Override public void onError(String message) { deny(); }
        });

        binding.spinnerRole.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, ROLES));
        adapter = new WeatherAdapters.SimpleCardAdapter();
        binding.rvAdminRoles.setLayoutManager(new LinearLayoutManager(this));
        binding.rvAdminRoles.setAdapter(adapter);

        binding.btnAssignRole.setOnClickListener(v -> assignRole());
    }

    private void assignRole() {
        String uid = binding.etRoleUid.getText() != null ? binding.etRoleUid.getText().toString().trim() : "";
        String email = binding.etRoleEmail.getText() != null ? binding.etRoleEmail.getText().toString().trim() : "";
        String name = binding.etRoleName.getText() != null ? binding.etRoleName.getText().toString().trim() : "";
        String role = ROLES[binding.spinnerRole.getSelectedItemPosition()];

        if (uid.isEmpty() || email.isEmpty()) {
            Toast.makeText(this, "User UID and Email are required.", Toast.LENGTH_SHORT).show();
            return;
        }

        binding.btnAssignRole.setEnabled(false);
        firestore.assignRole(uid, email, name, role, new FirestoreRepository.Callback<Void>() {
            @Override
            public void onSuccess(Void data) {
                binding.btnAssignRole.setEnabled(true);
                binding.etRoleUid.setText("");
                binding.etRoleEmail.setText("");
                binding.etRoleName.setText("");
                Toast.makeText(UserManagementActivity.this, "Role " + role + " assigned to " + email, Toast.LENGTH_LONG).show();
                loadRoles();
            }

            @Override
            public void onError(String message) {
                binding.btnAssignRole.setEnabled(true);
                Toast.makeText(UserManagementActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void loadRoles() {
        firestore.fetchAdminRoles(new FirestoreRepository.Callback<List<CloudModels.AdminRoleRecord>>() {
            @Override
            public void onSuccess(List<CloudModels.AdminRoleRecord> list) {
                List<WeatherAdapters.SimpleCardItem> items = new ArrayList<>();
                items.add(new WeatherAdapters.SimpleCardItem(
                        "Bootstrapped Super Admin",
                        FirestoreRepository.BOOTSTRAPPED_SUPER_ADMIN_EMAIL,
                        "SUPER_ADMIN",
                        "Protected root administrator via verified email claim",
                        null, null, null, null, null
                ));
                if (list != null) {
                    for (CloudModels.AdminRoleRecord r : list) {
                        items.add(new WeatherAdapters.SimpleCardItem(
                                (r.displayName != null && !r.displayName.isEmpty()) ? r.displayName : r.email,
                                r.email + " • UID: " + r.userId,
                                r.role,
                                "Assigned by: " + r.assignedBy,
                                null, null, null, null, null
                        ));
                    }
                }
                adapter.submit(items);
            }

            @Override
            public void onError(String message) {
                Toast.makeText(UserManagementActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void deny() {
        Toast.makeText(this, R.string.access_denied, Toast.LENGTH_LONG).show();
        finish();
    }
}
