package dev.stardive.android;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import dev.stardive.core.ModelChoice;
import dev.stardive.core.Models;
import dev.stardive.core.Provider;
import java.util.ArrayList;
import java.util.List;

public final class MainActivity extends Activity {
    private TextView status, keyState, result;
    private EditText model, fallback, url, modelKey, soniox;
    private Spinner providers;
    private Switch screenshots;
    private Button talk;
    private dev.stardive.android.Settings settings;
    private Provider shown;

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = new dev.stardive.android.Settings(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), dp(40), dp(24), dp(24));
        TextView title = new TextView(this);
        title.setText("Stardive");
        title.setTextSize(30);
        title.setTextColor(Color.WHITE);
        status = new TextView(this);
        status.setTextColor(Color.LTGRAY);
        status.setPadding(0, dp(8), 0, dp(16));
        col.addView(title);
        col.addView(status);

        col.addView(button("1. Turn on Stardive in Accessibility settings", new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        }));

        col.addView(heading("2. Choose the AI model"));
        providers = new Spinner(this);
        List<String> names = new ArrayList<>();
        for (Provider p : Provider.ALL) names.add(p.name);
        providers.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        providers.setSelection(Provider.ALL.indexOf(settings.provider()));
        col.addView(providers);

        url = field("Address, e.g. https://host.example/v1", false);
        col.addView(url);
        model = field("Model name (empty = Stardive's default pair)", false);
        col.addView(model);
        col.addView(button("Choose from the provider's models", new View.OnClickListener() {
            @Override public void onClick(View v) { loadModels(); }
        }));
        fallback = field("Backup model (optional, same provider)", false);
        col.addView(fallback);
        keyState = new TextView(this);
        keyState.setTextColor(Color.LTGRAY);
        keyState.setTextSize(12);
        keyState.setPadding(0, dp(12), 0, 0);
        col.addView(keyState);
        modelKey = field("API key for this provider", true);
        col.addView(modelKey);
        screenshots = new Switch(this);
        screenshots.setText("Send screenshots (vision models only)");
        screenshots.setTextColor(Color.WHITE);
        screenshots.setPadding(0, dp(12), 0, dp(4));
        col.addView(screenshots);

        col.addView(heading("3. Speech"));
        soniox = field("Soniox API key", true);
        col.addView(soniox);

        col.addView(button("Save", new View.OnClickListener() {
            @Override public void onClick(View v) { save(true); }
        }));
        col.addView(button("Test the model", new View.OnClickListener() {
            @Override public void onClick(View v) { test(); }
        }));
        result = new TextView(this);
        result.setTextColor(Color.LTGRAY);
        result.setTextSize(13);
        result.setPadding(0, dp(6), 0, dp(6));
        col.addView(result);

        talk = new Button(this);
        talk.setTextSize(18);
        talk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggle(); }
        });
        col.addView(talk, new LinearLayout.LayoutParams(-1, dp(64)));
        TextView note = new TextView(this);
        note.setText("A model decides the taps and can make mistakes. Your speech goes to Soniox; what you said, a "
                + "screenshot (password fields blacked out) and the on-screen text go to the provider you chose. "
                + "Don't leave it unattended.");
        note.setTextColor(Color.GRAY);
        note.setTextSize(12);
        note.setPadding(0, dp(24), 0, 0);
        col.addView(note);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        scroll.setBackgroundColor(Color.rgb(16, 16, 20));
        setContentView(scroll);

        providers.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int i, long id) { show(Provider.ALL.get(i), shown != null); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
    }

    private TextView heading(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(16);
        t.setPadding(0, dp(20), 0, dp(4));
        return t;
    }

    private Button button(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private EditText field(String hint, boolean secret) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (secret ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_VARIATION_URI));
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.GRAY);
        e.setSingleLine(true);
        e.setTextSize(14);
        return e;
    }

    /** Shows a provider's saved settings; keeps what was typed for the one being left. */
    private void show(Provider p, boolean keepLeaving) {
        if (keepLeaving && shown != null && shown != p) {
            settings.save(typed(shown));
            if (modelKey.getText().length() > 0) {
                try { settings.saveApiKey(shown, modelKey.getText().toString().trim()); } catch (Exception ignored) { }
            }
        }
        shown = p;
        settings.select(p);
        ModelChoice c = settings.load(p);
        model.setText(c.model);
        fallback.setText(c.fallback);
        url.setText(c.baseUrl);
        url.setVisibility(p.custom ? View.VISIBLE : View.GONE);
        screenshots.setChecked(c.screenshots);
        modelKey.setText("");
        boolean saved = settings.apiKey(p) != null;
        keyState.setText(saved ? p.name + " key saved. Type a new one to replace it."
                : p.keyOptional ? "A key is optional for this provider." : "Add your " + p.name + " API key.");
        result.setText(p == Provider.OPENROUTER ? "Leave the model empty to use Stardive's default: DeepSeek, then GPT as a backup." : "");
        refresh();
    }

    private ModelChoice typed(Provider p) {
        return new ModelChoice(p, model.getText().toString(), fallback.getText().toString(), url.getText().toString(), screenshots.isChecked());
    }

    private boolean save(boolean say) {
        try {
            ModelChoice c = typed(shown);
            settings.save(c);
            if (modelKey.getText().length() > 0) settings.saveApiKey(shown, modelKey.getText().toString().trim());
            if (soniox.getText().length() > 0) settings.saveSonioxKey(soniox.getText().toString().trim());
            modelKey.setText("");
            soniox.setText("");
            if (c.problem() != null) { result.setText(c.problem()); refresh(); return false; }
            if (say) Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Could not store the keys securely", Toast.LENGTH_LONG).show();
            return false;
        }
        show(shown, false);
        return true;
    }

    /** The key typed for this provider, else the saved one. */
    private String currentKey() {
        String t = modelKey.getText().toString().trim();
        if (!t.isEmpty()) return t;
        String saved = settings.apiKey(shown);
        return saved == null ? "" : saved;
    }

    private void loadModels() {
        final ModelChoice c = typed(shown);
        final String key = currentKey();
        if (shown.custom && c.problem() != null && Provider.checkUrl(url.getText().toString()) != null) { result.setText(Provider.checkUrl(url.getText().toString())); return; }
        if (key.isEmpty() && !shown.keyOptional) { result.setText("Type your " + shown.name + " API key first, then try again."); return; }
        result.setText("Loading models…");
        new Thread() {
            @Override public void run() {
                try {
                    final List<String> names = Models.list(c, key);
                    runOnUiThread(new Runnable() { @Override public void run() { pick(names); } });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() { @Override public void run() { result.setText(String.valueOf(e.getMessage())); } });
                }
            }
        }.start();
    }

    private void pick(final List<String> names) {
        result.setText(names.size() + " models");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        final EditText filter = field("Filter", false);
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>(names));
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        box.addView(filter);
        box.addView(list, new ViewGroup.LayoutParams(-1, dp(360)));
        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { adapter.getFilter().filter(s); }
            @Override public void afterTextChanged(Editable s) { }
        });
        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Choose a model").setView(box).setNegativeButton("Close", null).create();
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                (fallback.hasFocus() ? fallback : model).setText(adapter.getItem(i));
                dialog.dismiss();
            }
        });
        dialog.show();
    }

    private void test() {
        if (!save(false)) return;
        final ModelChoice c = settings.load(shown);
        final String key = currentKey();
        if (key.isEmpty() && !shown.keyOptional) { result.setText("Add your " + shown.name + " API key first."); return; }
        result.setText("Testing…");
        new Thread() {
            @Override public void run() {
                String message;
                try { message = Models.test(c, key); } catch (Exception e) { message = String.valueOf(e.getMessage()); }
                final String shownMessage = message;
                runOnUiThread(new Runnable() { @Override public void run() { result.setText(shownMessage); } });
            }
        }.start();
    }

    private void toggle() {
        if (SessionService.running != null) {
            startService(new Intent(this, SessionService.class).setAction(SessionService.STOP));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;
        }
        if (!save(false)) return;
        SessionService.problem = "";
        startForegroundService(new Intent(this, SessionService.class));
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) toggle();
        else status.setText("Microphone access was denied.");
    }

    @Override protected void onResume() {
        super.onResume();
        SessionService.onChange = new Runnable() {
            @Override public void run() { runOnUiThread(new Runnable() { @Override public void run() { refresh(); } }); }
        };
        refresh();
    }

    @Override protected void onPause() {
        SessionService.onChange = null;
        if (shown != null) settings.save(typed(shown));
        super.onPause();
    }

    private void refresh() {
        boolean on = SessionService.running != null;
        talk.setText(on ? "Stop" : "Talk");
        String problem = SessionService.problem;
        Provider p = shown == null ? settings.provider() : shown;
        if (!problem.isEmpty()) status.setText(problem);
        else if (on) status.setText("Listening. Leave the app and speak.");
        else if (StardiveAccessibility.instance == null) status.setText("Accessibility is off for Stardive.");
        else if (settings.apiKey(p) == null && !p.keyOptional || settings.sonioxKey() == null) status.setText("Add your API keys.");
        else status.setText("Tap Talk, then leave the app and speak.");
    }
}
