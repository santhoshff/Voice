package dev.stardive.android;

import android.content.Context;
import android.content.SharedPreferences;
import dev.stardive.core.ModelChoice;
import dev.stardive.core.Provider;

/** The chosen provider and model (plain) and each provider's API key (encrypted). */
final class Settings {
    private final SharedPreferences plain;
    private final Prefs keys;

    Settings(Context c) {
        plain = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
        keys = new Prefs(c);
    }

    Provider provider() { return Provider.byId(plain.getString("provider", Provider.OPENROUTER.id)); }

    void select(Provider p) { plain.edit().putString("provider", p.id).apply(); }

    /** The saved choice for a provider; models and addresses are remembered per provider. */
    ModelChoice load(Provider p) {
        return new ModelChoice(p, plain.getString("model." + p.id, ""), plain.getString("fallback." + p.id, ""),
                plain.getString("url." + p.id, ""), plain.getBoolean("screenshots", true));
    }

    ModelChoice load() { return load(provider()); }

    void save(ModelChoice c) {
        plain.edit().putString("provider", c.provider.id).putString("model." + c.provider.id, c.model)
                .putString("fallback." + c.provider.id, c.fallback).putString("url." + c.provider.id, c.baseUrl)
                .putBoolean("screenshots", c.screenshots).apply();
    }

    String apiKey(Provider p) {
        String key = keys.get("key." + p.id);
        return key != null || p != Provider.OPENROUTER ? key : keys.get("openrouter"); // the first version stored it here
    }

    void saveApiKey(Provider p, String key) throws Exception { keys.set("key." + p.id, key); }

    String sonioxKey() { return keys.get("soniox"); }

    void saveSonioxKey(String key) throws Exception { keys.set("soniox", key); }
}
