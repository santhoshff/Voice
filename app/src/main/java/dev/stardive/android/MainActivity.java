package dev.stardive.android;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {
    private TextView status;
    private EditText openRouter, soniox;
    private Button talk;
    private Prefs prefs;

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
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

        Button access = new Button(this);
        access.setText("1. Turn on Stardive in Accessibility settings");
        access.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        });
        col.addView(access);

        openRouter = field("2. OpenRouter API key");
        soniox = field("Soniox API key");
        col.addView(openRouter);
        col.addView(soniox);
        Button save = new Button(this);
        save.setText("Save keys");
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { saveKeys(); }
        });
        col.addView(save);

        talk = new Button(this);
        talk.setTextSize(18);
        talk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggle(); }
        });
        col.addView(talk, new LinearLayout.LayoutParams(-1, dp(64)));
        TextView note = new TextView(this);
        note.setText("A model decides the taps and can make mistakes. Your speech goes to Soniox; what you said, a "
                + "screenshot and the on-screen text go to OpenRouter. Don't leave it unattended.");
        note.setTextColor(Color.GRAY);
        note.setTextSize(12);
        note.setPadding(0, dp(24), 0, 0);
        col.addView(note);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(col);
        scroll.setBackgroundColor(Color.rgb(16, 16, 20));
        setContentView(scroll);
    }

    private EditText field(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setTextColor(Color.WHITE);
        e.setHintTextColor(Color.GRAY);
        e.setSingleLine(true);
        return e;
    }

    private void saveKeys() {
        try {
            if (openRouter.getText().length() > 0) prefs.set("openrouter", openRouter.getText().toString().trim());
            if (soniox.getText().length() > 0) prefs.set("soniox", soniox.getText().toString().trim());
            openRouter.setText("");
            soniox.setText("");
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Could not store the keys securely", Toast.LENGTH_LONG).show();
        }
        refresh();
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
        super.onPause();
    }

    private void refresh() {
        boolean on = SessionService.running != null;
        talk.setText(on ? "Stop" : "Talk");
        String problem = SessionService.problem;
        if (!problem.isEmpty()) status.setText(problem);
        else if (on) status.setText("Listening. Leave the app and speak.");
        else if (StardiveAccessibility.instance == null) status.setText("Accessibility is off for Stardive.");
        else if (prefs.get("openrouter") == null || prefs.get("soniox") == null) status.setText("Add your API keys.");
        else status.setText("Tap Talk, then leave the app and speak.");
    }
}
