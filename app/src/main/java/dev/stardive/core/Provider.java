package dev.stardive.core;

import java.net.URI;
import java.util.Arrays;
import java.util.List;

/** A place to send model requests. Every one but Anthropic speaks the OpenAI chat-completions protocol. */
public final class Provider {
    public final String id, name, baseUrl;
    public final boolean anthropic, custom, keyOptional;

    private Provider(String id, String name, String baseUrl, boolean anthropic, boolean custom, boolean keyOptional) {
        this.id = id; this.name = name; this.baseUrl = baseUrl;
        this.anthropic = anthropic; this.custom = custom; this.keyOptional = keyOptional;
    }

    private static Provider openai(String id, String name, String url) { return new Provider(id, name, url, false, false, false); }

    public static final Provider OPENROUTER = openai("openrouter", "OpenRouter", "https://openrouter.ai/api/v1");
    public static final Provider OPENAI = openai("openai", "OpenAI", "https://api.openai.com/v1");
    public static final Provider ANTHROPIC = new Provider("anthropic", "Anthropic", "https://api.anthropic.com/v1", true, false, false);
    public static final Provider GOOGLE = openai("google", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai");
    public static final Provider DEEPSEEK = openai("deepseek", "DeepSeek", "https://api.deepseek.com");
    public static final Provider GROQ = openai("groq", "Groq", "https://api.groq.com/openai/v1");
    public static final Provider MISTRAL = openai("mistral", "Mistral", "https://api.mistral.ai/v1");
    public static final Provider XAI = openai("xai", "xAI", "https://api.x.ai/v1");
    public static final Provider CUSTOM = new Provider("custom", "Custom (OpenAI-compatible URL)", "", false, true, true);

    public static final List<Provider> ALL = Arrays.asList(OPENROUTER, OPENAI, ANTHROPIC, GOOGLE, DEEPSEEK, GROQ, MISTRAL, XAI, CUSTOM);

    public static Provider byId(String id) {
        for (Provider p : ALL) if (p.id.equals(id)) return p;
        return OPENROUTER;
    }

    /** Whether the address is one a key may be sent to: https, a host, and no embedded credentials. */
    public static String checkUrl(String url) {
        try {
            URI u = new URI(url.trim());
            if (!"https".equalsIgnoreCase(u.getScheme())) return "The address must start with https://";
            if (u.getHost() == null || u.getHost().isEmpty()) return "The address has no host";
            if (u.getUserInfo() != null) return "The address must not contain a user name or password";
            if (u.getQuery() != null || u.getFragment() != null) return "Leave the query and # out of the address";
            return null;
        } catch (Exception e) {
            return "That is not a valid address";
        }
    }
}
