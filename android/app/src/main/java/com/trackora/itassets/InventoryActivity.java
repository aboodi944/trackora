package com.trackora.itassets;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class InventoryActivity extends Activity {
    private static final int IMPORT_BACKUP = 1;
    private SQLiteOpenHelper inventory;
    private LinearLayout rows;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        inventory = new SQLiteOpenHelper(this, "trackora-inventory.db", null, 2) {
            @Override
            public void onCreate(SQLiteDatabase db) {
                db.execSQL("CREATE TABLE asset (id INTEGER PRIMARY KEY, tag TEXT COLLATE NOCASE UNIQUE NOT NULL,"
                        + " model TEXT NOT NULL, location TEXT NOT NULL, assignee TEXT NOT NULL, backup_json TEXT)");
                createLicenseTable(db);
            }

            @Override
            public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
                if (oldVersion != 1 || newVersion != 2) {
                    throw new IllegalStateException("Missing inventory database migration");
                }
                db.execSQL("ALTER TABLE asset ADD COLUMN backup_json TEXT");
                createLicenseTable(db);
            }
        };

        LinearLayout screen = column();
        screen.setFitsSystemWindows(true);
        TextView title = new TextView(this);
        title.setText("Trackora Inventory");
        title.setTextSize(26);
        screen.addView(title);
        Button add = new Button(this);
        add.setText("Add asset");
        add.setOnClickListener(view -> editAsset(0, "", "", "", ""));
        screen.addView(add);
        Button scan = new Button(this);
        scan.setText("Scan barcode");
        scan.setOnClickListener(view -> new IntentIntegrator(this)
                .setPrompt("Scan an asset tag or serial number")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .initiateScan());
        screen.addView(scan);
        Button restore = new Button(this);
        restore.setText("Import Trackora backup");
        restore.setOnClickListener(view -> {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType("application/json");
            startActivityForResult(picker, IMPORT_BACKUP);
        });
        screen.addView(restore);
        ScrollView scroll = new ScrollView(this);
        rows = column();
        scroll.addView(rows);
        screen.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(screen);
        refresh();
    }

    private static void createLicenseTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE license (id TEXT PRIMARY KEY NOT NULL, backup_json TEXT NOT NULL)");
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        IntentResult scan = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (scan != null) {
            if (scan.getContents() != null && !scan.getContents().trim().isEmpty()) {
                openScannedAsset(scan.getContents().trim());
            }
            return;
        }
        if (requestCode != IMPORT_BACKUP || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        try (InputStream stream = getContentResolver().openInputStream(data.getData())) {
            if (stream == null) {
                throw new IllegalArgumentException("Backup cannot be opened");
            }
            Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8);
            StringBuilder json = new StringBuilder();
            char[] buffer = new char[8192];
            int count;
            while ((count = reader.read(buffer)) != -1) {
                if (json.length() + count > 20_000_000) {
                    throw new IllegalArgumentException("Backup is too large");
                }
                json.append(buffer, 0, count);
            }
            JSONObject backup = new JSONObject(json.toString());
            importBackup(backup.getJSONArray("assets"), backup.getJSONArray("licenses"));
            refresh();
            Toast.makeText(this, "Backup imported.", Toast.LENGTH_SHORT).show();
        } catch (Exception invalidBackup) {
            Toast.makeText(this, "Import failed. Check the backup for invalid or duplicate records.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void openScannedAsset(String code) {
        try (Cursor assets = inventory.getReadableDatabase().rawQuery(
                "SELECT id, tag, model, location, assignee FROM asset WHERE tag = ?",
                new String[]{code})) {
            if (assets.moveToFirst()) {
                editAsset(assets.getLong(0), assets.getString(1), assets.getString(2),
                        assets.getString(3), assets.getString(4));
                return;
            }
        }

        // Imported web records keep serial numbers in the original asset JSON.
        try (Cursor assets = inventory.getReadableDatabase().rawQuery(
                "SELECT id, tag, model, location, assignee, backup_json FROM asset WHERE backup_json IS NOT NULL",
                null)) {
            int matchPosition = -1;
            while (assets.moveToNext()) {
                String serial;
                try {
                    serial = new JSONObject(assets.getString(5)).optString("serialNumber");
                } catch (org.json.JSONException invalidRecord) {
                    continue;
                }
                if (code.equalsIgnoreCase(serial)) {
                    if (matchPosition >= 0) {
                        Toast.makeText(this, "Multiple assets have this serial number. Scan the asset tag.",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    matchPosition = assets.getPosition();
                }
            }
            if (matchPosition >= 0 && assets.moveToPosition(matchPosition)) {
                editAsset(assets.getLong(0), assets.getString(1), assets.getString(2),
                        assets.getString(3), assets.getString(4));
                return;
            }
        }
        editAsset(0, code, "", "", "");
    }

    private void importBackup(JSONArray assets, JSONArray licenses) throws org.json.JSONException {
        SQLiteDatabase db = inventory.getWritableDatabase();
        db.beginTransaction();
        try {
            for (int index = 0; index < assets.length(); index++) {
                JSONObject asset = assets.getJSONObject(index);
                String tag = asset.getString("tag").trim();
                String model = asset.getString("model").trim();
                if (tag.isEmpty() || model.isEmpty()) {
                    throw new IllegalArgumentException("Asset tag and model are required");
                }
                ContentValues row = new ContentValues();
                row.put("tag", tag);
                row.put("model", model);
                row.put("location", asset.optString("location"));
                row.put("assignee", asset.optString("assignedUser"));
                row.put("backup_json", asset.toString());
                db.insertOrThrow("asset", null, row);
            }
            for (int index = 0; index < licenses.length(); index++) {
                JSONObject license = licenses.getJSONObject(index);
                ContentValues row = new ContentValues();
                row.put("id", license.getString("id"));
                row.put("backup_json", license.toString());
                db.insertOrThrow("license", null, row);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        layout.setPadding(padding, padding, padding, padding);
        return layout;
    }

    private void refresh() {
        rows.removeAllViews();
        try (Cursor assets = inventory.getReadableDatabase().rawQuery(
                "SELECT id, tag, model, location, assignee FROM asset ORDER BY tag", null)) {
            if (assets.getCount() == 0) {
                TextView empty = new TextView(this);
                empty.setText("No assets saved on this device.");
                rows.addView(empty);
            }
            while (assets.moveToNext()) {
                long id = assets.getLong(0);
                String tag = assets.getString(1);
                String model = assets.getString(2);
                String location = assets.getString(3);
                String assignee = assets.getString(4);
                Button row = new Button(this);
                row.setAllCaps(false);
                row.setText(tag + " · " + model + "\n" + location + " · "
                        + (assignee.isEmpty() ? "Unassigned" : assignee));
                row.setOnClickListener(view -> editAsset(id, tag, model, location, assignee));
                rows.addView(row);
            }
        }
    }

    private EditText field(LinearLayout form, String label, String value) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setHint(label);
        input.setText(value);
        form.addView(input);
        return input;
    }

    private void editAsset(long id, String tag, String model, String location, String assignee) {
        LinearLayout form = column();
        EditText tagInput = field(form, "Asset tag", tag);
        EditText modelInput = field(form, "Model", model);
        EditText locationInput = field(form, "Location", location);
        EditText assigneeInput = field(form, "Assigned to", assignee);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(id == 0 ? "Add asset" : "Edit asset")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String assetTag = tagInput.getText().toString().trim();
            String assetModel = modelInput.getText().toString().trim();
            if (assetTag.isEmpty() || assetModel.isEmpty()) {
                Toast.makeText(this, "Enter an asset tag and model.", Toast.LENGTH_SHORT).show();
                return;
            }
            ContentValues record = new ContentValues();
            record.put("tag", assetTag);
            record.put("model", assetModel);
            record.put("location", locationInput.getText().toString().trim());
            record.put("assignee", assigneeInput.getText().toString().trim());
            SQLiteDatabase db = inventory.getWritableDatabase();
            try {
                if (id == 0) {
                    db.insertOrThrow("asset", null, record);
                } else {
                    db.update("asset", record, "id = ?", new String[]{Long.toString(id)});
                }
            } catch (android.database.sqlite.SQLiteConstraintException duplicateTag) {
                tagInput.setError("This asset tag is already in use.");
                return;
            }
            dialog.dismiss();
            refresh();
        });
    }

    @Override
    protected void onDestroy() {
        inventory.close();
        super.onDestroy();
    }
}
