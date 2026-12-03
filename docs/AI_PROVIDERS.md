# AI providers

Ultron works without AI. With no provider configured, the app does all of the following on the device:

- categorising;
- titling, summarising and tagging;
- extracting tasks and dates;
- detecting duplicates and linking related entries;
- semantic search, using concept expansion and local hashed embeddings;
- answering assistant questions by retrieval.

An AI provider makes the organisation smarter. For each capture, the model receives:

- the capture text, clipped at about 28k characters;
- your category list;
- up to 12 related entry titles and summaries.

Every AI result is validated before it is stored:

- unknown categories are rejected;
- dates that do not appear in the text are dropped;
- due dates that do not match a validated date are dropped;
- links to entries that were not offered as candidates are dropped.

The original text is never changed. If AI fails, the on-device result stays in place and the entry shows the error and a **Retry** button.

Configure a provider in **Settings → AI provider**. Pick a provider, check the base URL and model, enter a key if one is needed, then tap **Test** and **Save & use**. To organise entries that were captured offline, use **Settings → Re-organise all offline entries with AI**.

## Subscriptions are not API access

| Provider | What you need | Notes |
|---|---|---|
| **Google Gemini** | An API key from **Google AI Studio** (aistudio.google.com → Get API key) | Gemini Advanced / Google One AI plans do **not** include API keys. The API has a free tier with rate limits, and paid usage is billed per token. Default model `gemini-2.5-flash`; embeddings `gemini-embedding-001`. |
| **Anthropic Claude** | An API key from **console.anthropic.com** | Claude.ai Pro/Max subscriptions do **not** include API credits; API usage is pre-paid separately. Default model `claude-haiku-5-5`. Anthropic has no embeddings API, so search uses on-device embeddings. |
| **OpenAI** | An API key from **platform.openai.com** | ChatGPT Plus does **not** include API access. Default `gpt-4.1-mini`; embeddings `text-embedding-3-small`. Any OpenAI-compatible service (OpenRouter, Groq, Together…) works if you change the base URL. |
| **Local model** | Ollama or LM Studio on a computer you control | Free and private. See below. |
| **Ultron Relay** | Your own server running `relay/ultron_relay.py` | The provider key never touches the phone. |

## Key security

- **Storage.** Keys are encrypted with an AES-256-GCM key held in the **Android Keystore**, which cannot be exported from the device. Only the ciphertext is stored, in a private preferences file.
- **Backups.** That file is excluded from Android cloud backup and device-to-device transfer, and from Ultron's own exports and backups.
- **Where keys are sent.** Keys are only sent to the configured provider, in headers and never in URLs. They are never logged and are redacted from any error text.
- **Encrypted transport.** HTTPS is mandatory for every public host. Plain HTTP is accepted only for private or LAN addresses (`10.x`, `192.168.x`, `172.16–31.x`, `localhost`, `*.local`, Tailscale `100.64/10` and `*.ts.net`), so a local model on your own network works.
- **Visibility.** Every AI call is recorded in **Settings → AI usage log**, with operation, model, duration, tokens and errors (never content or keys).

There is no Ultron-run server. The app talks directly to the provider you chose, or to your own relay.

## Local models (Ollama / LM Studio)

1. **Install Ollama** on a PC or Mac and pull a model:
   ```
   ollama pull llama3.1:8b
   ollama pull nomic-embed-text   # optional, for better semantic search
   ```
2. **Let it accept LAN connections.** Set `OLLAMA_HOST=0.0.0.0` and restart Ollama.
3. **Configure the app.** In Ultron, choose **Local model** and set the base URL to `http://<computer-ip>:11434/v1`. Leave the key blank.
4. **Check it.** Tap **List** to choose from the installed models, then tap **Test**.

LM Studio works the same way: enable its server and use `http://<ip>:1234/v1`. Away from home, use Tailscale and the machine's `100.x` address or `*.ts.net` name.

Small models (7–8B) follow the JSON format reasonably well. If a model returns invalid JSON, the capture keeps its on-device organisation and shows the error.

## Ultron Relay (keys stay on your server)

`relay/ultron_relay.py` is a single-file, standard-library Python proxy that speaks the OpenAI format. The phone holds only a relay token, and the relay adds your real provider key.

1. **Start the relay:**
   ```
   export RELAY_TOKEN=$(python3 -c "import secrets;print(secrets.token_urlsafe(32))")
   export UPSTREAM_BASE_URL=https://api.openai.com/v1           # or Gemini: https://generativelanguage.googleapis.com/v1beta/openai
   export UPSTREAM_API_KEY=sk-...                               # your provider key
   export UPSTREAM_MODEL=gpt-4.1-mini
   export UPSTREAM_EMBED_MODEL=text-embedding-3-small           # optional
   export RELAY_BIND=0.0.0.0                                    # default 127.0.0.1
   python3 relay/ultron_relay.py
   ```
2. **Configure the app.** In Ultron, choose **Ultron Relay**. Set the base URL to `http://<server-ip>:8787/v1`, or to an `https://` URL when the relay is behind a TLS reverse proxy. Use model `default` and paste the relay token.

**Exposure rules.** Expose the relay only on a private network (LAN or Tailscale) or behind HTTPS. The app refuses plain HTTP to public hosts.

**Running the tests:** `python3 -m unittest relay/test_relay.py`.

## Troubleshooting

| Message | Meaning |
|---|---|
| *Authentication failed* | The key is wrong or revoked, or the account has no API access or billing. |
| *Rate limited / quota exceeded* | Free-tier limits. Ultron retries automatically, up to 4 attempts with backoff. |
| *Plain HTTP is only allowed for local network addresses* | Use `https://`, or a private IP address or hostname. |
| *Model did not return valid JSON* | Try a larger model. The on-device result is kept. |
