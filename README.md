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
# once per project: the provider key lives in Secret Manager, not in the image
gcloud secrets create cheap-api-key --replication-policy=automatic
echo -n "sk-..." | gcloud secrets versions add cheap-api-key --data-file=-

gcloud run deploy translator \
  --source . \
  --region europe-west1 \
  --allow-unauthenticated \
  --min-instances=1 \
  --set-env-vars GOOGLE_CLIENT_ID=...,GOOGLE_CLIENT_SECRET=...,ADMIN_EMAILS=aschoerk@googlemail.com \
  --set-secrets CHEAP_API_KEY=cheap-api-key:latest

just logs            # last 200 log lines of the deployed service
just logs-errors     # only severity>=ERROR
```

## Debugging a failed login
A rejected Google login used to redirect to `/login?error`, which this app does not serve —
the request fell through to the "go to Google" entry point and looped without ever saying why.
Now:

* The browser lands on the **public `/login-failed` page**, which shows the error code
  (`redirect_uri_mismatch`, `invalid_client`, `access_denied`, an `UnknownHostException`
  root cause, …), the request, the time and the **exact `redirect_uri` this request expects** —
  the value that has to be registered in the Google Cloud console.
* The same information is written as a single ERROR line by the `translator.login` logger:
  ```
  ERROR translator.login : Google login FAILED – code=redirect_uri_mismatch description=Bad Redirect URI errorUri=- rootCause=OAuth2AuthenticationException: [invalid_request] request=GET /login/oauth2/code/google?... remote=203.0.113.9
  ```
* Successful logins log `Google login OK – user=… admin=…`, anonymous requests log
  `No authenticated session – redirecting GET /admin to Google`, and a `403` on `/admin`
  logs the account that was refused.
* At startup a configuration block lists the OAuth client id, registered scopes, the
  `redirect_uri` template, the admin allow-list, the cheap provider and whether
  `GOOGLE_CLIENT_SECRET` / `CHEAP_API_KEY` are present — usually enough to spot a wrong or
  missing environment variable without a shell.
* Requests are logged with method, path and final status: at WARN for `4xx`, at ERROR for
  `5xx`, at DEBUG otherwise.

Log levels (all default to `INFO`, everything goes to stdout):

| Variable | Effect |
| --- | --- |
| `LOG_LEVEL_SECURITY=DEBUG` | Every filter decision of the security chain and the complete authorization redirect — including the effective `redirect_uri` — plus the token exchange. |
| `LOG_LEVEL_APP=DEBUG` | One line per handled request, and the stack trace of a login failure. |
| `LOG_LEVEL_HTTP=DEBUG` | Request/response bodies of the translation provider calls. |
| `LOG_LEVEL_ROOT` | Overrides everything else. |

```bash
LOG_LEVEL_SECURITY=DEBUG just run          # docker container, logs on the terminal
gcloud run services update translator --region europe-west4 \
  --update-env-vars LOG_LEVEL_SECURITY=DEBUG   # same for Cloud Run
```

## Administration page (`/admin`)
Signed-in users whose Google address is listed in `translator.admin.emails`
(default `aschoerk@googlemail.com`, override with `ADMIN_EMAILS=a@x,b@y`) see an
*Administration* link; everyone else gets `403` there.

The page configures the cheap/free-tier translation provider:

| Control | What it does |
| --- | --- |
| **Provider** | Pre-selects a known OpenAI-compatible provider (OpenRouter, Groq, Gemini, Cerebras, Mistral, Together) or *Custom*. |
| **Base URL** | Editable endpoint, e.g. `https://openrouter.ai/api/v1`. |
| **Test provider connection** | Calls `GET {base}/models` with the server-side key and loads the model list. |
| **Model** | Picked from that list; ids ending in `:free` are sorted first and marked *(free)*. |
| **Improve model** | Optional second model for `/improve`; *same as translation model* (default) reuses the model above. |
| **Test model** | Sends one tiny translation prompt (`"Good morning"` → German) and shows the answer plus latency. |
| **Save settings** | Persists provider / base URL / model server-side. |

The API key is **never** entered in the browser and never returned by the API: it comes from
the `CHEAP_API_KEY` environment variable (a Cloud Run secret), and the page only reports
whether it is configured. Provider failures surface as `{"error": "...", "status": 429}`
style JSON from `/api/admin/**`.

Settings are stored in `translator.cheap.settings-file`
(default `${java.io.tmpdir}/translator-cheap.json`, i.e. `/tmp` in the container). Cloud Run's
`/tmp` is per-instance and disappears when an instance is recycled — with
`--min-instances=1` that is rare, and `CHEAP_PROVIDER` / `CHEAP_BASE_URL` / `CHEAP_MODEL`
pre-seed the same values at deploy time so a fresh instance starts with a sane default.

The saved selection is used by `POST /api/translate`, which takes an explicit `source`:

| `source` | Payload | Behaviour |
| --- | --- | --- |
| `"server"` | only `text` / `fromLang` / `toLang` | Uses the admin's provider, model **and** the `CHEAP_API_KEY` secret. Sending `providerUrl`, `apiKey` or `model` as well is rejected with `400`. `503` when nothing is configured. |
| `"own"` | plus `providerUrl` / `apiKey` / `model` | Uses the caller's provider and key; nothing is ever taken from the server. All three are required. |
| absent | — | Backwards compatible: an empty triple means `server`, a complete triple means `own`, a partial triple is rejected. |

The guarantee this enforces: **the server key is only ever used with the administrator's URL
and model.** A caller can neither override the model (`source=server` + `model=...` → `400`)
nor pair the shared key with a provider of its own choosing (a partial triple is never filled
in from the server). The translator page always sends `source` explicitly.

## Two views: `/translate` and `/improve`
Both URLs render the same page and differ only in the visible panel, so a bookmark of either
reopens exactly that view (`/` is an alias of `/translate`). Switching tabs is client-side
(`history.pushState`), the tabs are real `<a href>` links so they also work without JavaScript,
and back/forward moves between the two panels without a reload.

`/improve` corrects grammar, spelling, punctuation and style of a **single** text and keeps its
language (`Detect automatically` lets the model decide). It uses the same provider selection as
translating:

| `source` | Model used |
| --- | --- |
| `"server"` | the administrator's *improve model*, or their translation model when none was chosen (`GET /api/settings` returns both as `improveModel`) |
| `"own"` | the caller's own `providerUrl` / `apiKey` / `model`, chosen in the improve panel |

`POST /api/improve` takes `{source, text, lang, providerUrl?, apiKey?, model?}` and answers
`{"improvement": "…"}`. The same invariants as `/api/translate` apply (server key only with
the administrator's URL and model). The language and model of the improve panel are remembered
in `localStorage` (`translator.improveLang`, `translator.improveModel`).

Example key values: OpenRouter free models (`meta-llama/llama-3.3-70b-instruct:free`,
`deepseek/deepseek-r1:free`), Groq (`llama-3.3-70b-versatile`), Gemini
(`gemini-2.0-flash` via the `/v1beta/openai/` endpoint).

## Usage
- Every page requires login; visiting the app redirects straight to Google (no login button).
- An existing session (or a Google SSO session) skips the prompt.
- **Provider source** at the top of the page:
  - *Server default — free* is offered as soon as an administrator has chosen provider, base URL
    and model on `/admin` (and `CHEAP_API_KEY` is set). It is preselected for every user, sends
    `source=server` with **no** provider, key or model, and the app translates with the
    administrator's model and the server-side key (`GET /api/settings` exposes name/URL/model
    only, never the key). The model is fixed – the server rejects any attempt to override it.
  - *My own provider* keeps the previous behaviour: your own base URL, API key and model, all in
    `localStorage` of this browser.
  - The choice is remembered per browser; if the server provider disappears, the page falls back
    to your own.
- **Test Connection** calls the provider's `GET /models` and shows the result, so URL + key
  problems surface immediately (invalid key, wrong base URL, unreachable host).
- **Model** is chosen from the returned list (filter box appears for large catalogues).
  In *Server default* mode the model is fixed by the administrator and the list is read-only.
  Provider URL, key, model list and the selected model persist in `localStorage` on change;
  everything except the key stays in the field values too.
- **From / To** are labelled listboxes; a swap button (⇄) exchanges them. Both group
  languages under *Most used* first, then the full alphabetical list. The pair is
  remembered in `localStorage` and sent to the provider as language names.
- Translate any language pair via the proxy. A missing server provider answers `503` with a
  message that an administrator has to configure one.

## Local Docker networking
On this machine Docker's default bridge has no egress (host firewall drops NAT), so the
container cannot resolve/reach Google and OAuth login loops on `?error`. `just run` therefore
uses `--network host`. If egress works on your host, plain `-p 8080:8080` is equivalent.

```bash
# same thing by hand
docker run --rm --network host -e GOOGLE_CLIENT_ID=... -e GOOGLE_CLIENT_SECRET=... translator-run
```

No database. The translator page keeps its own provider settings in the browser; the only
server-side state is the small `/admin` settings file (provider / base URL / model).
Provider API keys are never persisted server-side — the shared admin key comes from the
`CHEAP_API_KEY` secret and per-user keys stay in `localStorage`.
