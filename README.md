# Cloud Run Translator

Spring Boot + Docker + Google OAuth + client-side API key storage + OpenAI-compatible translation proxy.

## Build & run locally
```bash
mvn clean package
just build            # mvn package + docker build -t translator-run .
just run              # publishes 8080 (needs GOOGLE_CLIENT_ID / GOOGLE_CLIENT_SECRET)
```

### Local hostname for OAuth
Google requires an exact match on the redirect URI, so local tests use a stable hostname
instead of `localhost`:

```
# /etc/hosts
127.0.0.1  local-translator.cloud
```

Then open **http://local-translator.cloud:8080/** (works with both the Docker container and
the VS Code `TranslatorApplication` debug configuration).

Spring builds the redirect URI from the request host, so this hostname yields
`http://local-translator.cloud:8080/login/oauth2/code/google`. That exact URI must be
registered on the OAuth client (see below), otherwise Google answers
`Error 400: redirect_uri_mismatch`.

## Google OAuth setup
1. Create OAuth client in Google Cloud Console (Web application).
2. Authorized redirect URIs:
   - `http://local-translator.cloud:8080/login/oauth2/code/google` (local)
   - `https://YOUR-CLOUD-RUN-URL/login/oauth2/code/google` (Cloud Run)
3. Set env vars `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`.

## Deploy to Cloud Run
```bash
gcloud run deploy translator \
  --source . \
  --region europe-west1 \
  --allow-unauthenticated \
  --min-instances=1 \
  --set-env-vars GOOGLE_CLIENT_ID=...,GOOGLE_CLIENT_SECRET=...
```

## Usage
- Every page requires login; visiting the app redirects straight to Google (no login button).
- An existing session (or a Google SSO session) skips the prompt.
- **Test Connection** calls the provider's `GET /models` and shows the result, so URL + key
  problems surface immediately (invalid key, wrong base URL, unreachable host).
- **Model** is chosen from the returned list (filter box appears for large catalogues).
  Provider URL, key, model list and the selected model persist in `localStorage` on change;
  everything except the key stays in the field values too.
- **From / To** are labelled listboxes; a swap button (⇄) exchanges them. Both group
  languages under *Most used* first, then the full alphabetical list. The pair is
  remembered in `localStorage` and sent to the provider as language names.
- Enter provider base URL (e.g. `https://api.openai.com/v1`), API key, pick a model.
- Keys stay in browser `localStorage` only.
- Translate any language pair via the proxy.

## Local Docker networking
On this machine Docker's default bridge has no egress (host firewall drops NAT), so the
container cannot resolve/reach Google and OAuth login loops on `?error`. `just run` therefore
uses `--network host`. If egress works on your host, plain `-p 8080:8080` is equivalent.

```bash
# same thing by hand
docker run --rm --network host -e GOOGLE_CLIENT_ID=... -e GOOGLE_CLIENT_SECRET=... translator-run
```

No database. Server is stateless. API keys never stored server-side.
