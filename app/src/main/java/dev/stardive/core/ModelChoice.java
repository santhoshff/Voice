package dev.stardive.core;

/** Which model to use: a provider, a model name, an optional backup model, and whether to send screenshots. */
public final class ModelChoice {
    public final Provider provider;
    /** Empty on OpenRouter means Stardive's built-in fast-then-accurate pair. */
    public final String model, fallback, baseUrl;
    public final boolean screenshots;

    public ModelChoice(Provider provider, String model, String fallback, String baseUrl, boolean screenshots) {
        this.provider = provider;
        this.model = model.trim(); this.fallback = fallback.trim(); this.baseUrl = baseUrl.trim();
        this.screenshots = screenshots;
    }

    public boolean usesBuiltInPair() { return provider == Provider.OPENROUTER && model.isEmpty(); }

    /** The address requests go to, without a trailing slash. */
    public String endpoint() {
        String url = provider.custom ? baseUrl : provider.baseUrl;
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return url;
    }

    /** What is missing or wrong, or null. */
    public String problem() {
        if (provider.custom) {
            String bad = Provider.checkUrl(baseUrl);
            if (bad != null) return bad;
        }
        if (model.isEmpty() && !usesBuiltInPair()) return "Choose a model first.";
        return null;
    }
}
