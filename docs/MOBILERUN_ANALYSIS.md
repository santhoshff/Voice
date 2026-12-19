# What mobilerun 1.0 changes, and what Stardive took from it

Reviewed: [droidrun/mobilerun](https://github.com/droidrun/mobilerun) at commit `4b9a333` (2026-12-12, "1.0.0 unreleased").

## What the new version is

Mobilerun 1.0 is a rework of the framework around a thin `mobilerun-core` device layer. The LLM agent loop is no longer
in the framework: it lives in the separate `mobilerun-agents` add-on, and the README says first-class Claude/GPT operators
are "coming next". So there is no provider or model-picker code in the repo to port. What it does add:

| Feature in mobilerun 1.0 | Relevant to Stardive? | What we did |
|---|---|---|
| `ScreenProvider(mask=True)`: password fields replaced by `***` in screen text and blacked out in screenshots | Yes | Done. Password fields were already left out of the text; their regions are now also blacked out in the screenshot before it leaves the phone |
| `Operator.preflight(device)` / `Extension.check_bind`: check what is needed before running | Yes | Done as a **Test the model** button, and a session refuses to start with a clear message when the key, model or address is missing |
| Cloud task operators take `model`, `vision` and timeout settings; `--model` and `--vision` flags | Yes | Done: any provider and model, plus a **Send screenshots** switch. If a text-only model rejects the image, the request is retried without it |
| Secrets as `SecretStr`; diagnostics and errors omit secrets; `ToolInvocationError.code` never includes the message | Yes | Keys are encrypted with the Android Keystore, held per provider, and error messages are tested to never contain the key |
| Confirmation prompts: paid actions default Yes, destructive default No | Already covered | Stardive's 3-second cancellable countdown before send, post, pay, buy and delete |
| Macros: record a successful run and replay it with no LLM or tokens | Good idea, not done | Larger feature; replaying by element label rather than coordinates is the sturdy way. Suggested next step |
| Cloud phones, proxies, phone numbers, mailboxes, vault | No | Server-side features for cloud devices, not a phone's own voice assistant |
| Telemetry plumbing (opt-out via `DO_NOT_TRACK`) | No | Stardive collects nothing |

## Model selection

Providers: OpenRouter, OpenAI, Anthropic (native Messages API), Google Gemini, DeepSeek, Groq, Mistral, xAI, and any
OpenAI-compatible HTTPS address. Each has its own saved key. The model list is fetched live from the provider
(`GET /models`), so nothing here goes stale; names can also be typed. An optional backup model on the same provider is used
if the first fails before acting. OpenRouter with the model left empty keeps the original default pair.
