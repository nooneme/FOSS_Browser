package de.baumann.browser.activity;

import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import de.baumann.browser.R;
import de.baumann.browser.password.PasswordEntry;
import de.baumann.browser.password.PasswordVault;
import de.baumann.browser.unit.HelperUtils;
import de.baumann.browser.view.AdapterPasswords;
import de.baumann.browser.view.CatToast;

public class PasswordsActivity extends AppCompatActivity {

    private PasswordVault vault;
    private final List<PasswordEntry> entries = new ArrayList<>();
    private AdapterPasswords adapter;
    private RecyclerView recyclerView;
    private TextView emptyView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        HelperUtils.initTheme(this);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_passwords);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        Objects.requireNonNull(getSupportActionBar()).setDisplayHomeAsUpEnabled(true);

        vault = PasswordVault.getInstance(this);

        recyclerView = findViewById(R.id.recyclerViewPasswords);
        emptyView = findViewById(R.id.emptyView);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        adapter = new AdapterPasswords(entries, this::showEditDialog);
        recyclerView.setAdapter(adapter);

        View scrollDividerTop = findViewById(R.id.scrollDividerTop);
        View scrollDividerBottom = findViewById(R.id.scrollDividerBottom);
        if (scrollDividerTop != null && scrollDividerBottom != null) {
            HelperUtils.setupDialogDividers(recyclerView, scrollDividerTop, scrollDividerBottom);
        }

        FloatingActionButton fab = findViewById(R.id.fab_add_password);
        fab.setOnClickListener(v -> showEditDialog(null));

        loadEntries();
    }

    private void loadEntries() {
        entries.clear();
        entries.addAll(vault.getAll());
        adapter.notifyDataSetChanged();
        boolean empty = entries.isEmpty();
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        recyclerView.setVisibility(empty ? View.GONE : View.VISIBLE);
    }

    private void showEditDialog(@Nullable PasswordEntry entry) {
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_password_edit, null);
        TextInputLayout siteLayout = dialogView.findViewById(R.id.pwSiteLayout);
        TextInputLayout userLayout = dialogView.findViewById(R.id.pwUserLayout);
        TextInputLayout passLayout = dialogView.findViewById(R.id.pwPassLayout);
        TextInputEditText siteInput = dialogView.findViewById(R.id.pwSite);
        TextInputEditText userInput = dialogView.findViewById(R.id.pwUser);
        TextInputEditText passInput = dialogView.findViewById(R.id.pwPass);

        if (entry != null) {
            siteInput.setText(entry.getOrigin());
            userInput.setText(entry.getUsername());
            passInput.setText(entry.getPassword());
        }

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(entry == null ? R.string.pw_add_title : R.string.pw_edit_title)
                .setView(dialogView)
                .setPositiveButton(R.string.pw_save, null)
                .setNegativeButton(R.string.app_cancel, null);
        if (entry != null) {
            builder.setNeutralButton(R.string.pw_delete, null);
        }

        AlertDialog dialog = builder.create();
        dialog.show();

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            siteLayout.setError(null);
            userLayout.setError(null);
            passLayout.setError(null);

            String site = textOf(siteInput);
            String user = textOf(userInput);
            String pass = textOf(passInput);

            String origin = normalizeSite(site);
            if (origin == null) {
                siteLayout.setError(getString(R.string.pw_invalid_site));
                return;
            }
            if (user.isEmpty() || pass.isEmpty()) {
                if (user.isEmpty()) userLayout.setError(getString(R.string.pw_missing_fields));
                if (pass.isEmpty()) passLayout.setError(getString(R.string.pw_missing_fields));
                return;
            }

            PasswordEntry conflict = vault.find(origin, user);
            if (conflict != null && (entry == null || conflict.getId() != entry.getId())) {
                userLayout.setError(getString(R.string.pw_duplicate));
                return;
            }

            long id = entry == null ? 0 : entry.getId();
            vault.save(new PasswordEntry(id, origin, user, pass, System.currentTimeMillis()));
            dialog.dismiss();
            loadEntries();
            CatToast.show(this, entry == null ? R.string.pw_saved : R.string.pw_updated, 1);
        });

        if (entry != null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                vault.delete(entry.getId());
                dialog.dismiss();
                loadEntries();
                CatToast.show(this, R.string.pw_deleted, 1);
            });
        }
    }

    private static String textOf(TextInputEditText input) {
        return input.getText() == null ? "" : input.getText().toString().trim();
    }

    private static String normalizeSite(String input) {
        if (input == null) return null;
        String value = input.trim();
        if (value.isEmpty()) return null;
        if (!value.contains("://")) value = "https://" + value;
        return PasswordVault.originFromUrl(value);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_passwords, menu);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            finish();
        } else if (id == R.id.action_delete_all) {
            if (!entries.isEmpty()) {
                new MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.pw_delete_all)
                        .setMessage(R.string.pw_delete_all_confirm)
                        .setPositiveButton(R.string.pw_delete, (d, w) -> {
                            vault.deleteAll();
                            loadEntries();
                            CatToast.show(this, R.string.pw_deleted, 1);
                        })
                        .setNegativeButton(R.string.app_cancel, null)
                        .show();
            }
        }
        return true;
    }
}
