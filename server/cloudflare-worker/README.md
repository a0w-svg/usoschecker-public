# Free External API Key Hosting (Cloudflare Workers)

Host your USOS API **Consumer Key** and **Consumer Secret** on a free external service so they never need to be stored on your phone or computer.

Cloudflare Workers offers a free tier with **100,000 requests/day**, automatic HTTPS (`*.workers.dev`), and encrypted environment secrets.

## 2-Minute Setup

1. Register an application key at [`https://usosapps.vistula.edu.pl/developers/`](https://usosapps.vistula.edu.pl/developers/) to obtain your `Consumer Key` and `Consumer Secret`.
2. Install Node.js (18+) and authenticate Wrangler with your free Cloudflare account:
   ```sh
   cd server/cloudflare-worker
   npx wrangler login
   ```
3. Store your USOS credentials as encrypted Worker Secrets (they stay off Git and off client devices):
   ```sh
   npx wrangler secret put USOS_CONSUMER_KEY
   npx wrangler secret put USOS_CONSUMER_SECRET
   ```
4. *(Recommended for personal use)* Lock the worker with a bearer access token so only your devices can use it:
   ```sh
   npx wrangler secret put PROXY_ACCESS_TOKEN
   ```
5. Deploy to Cloudflare's global HTTPS edge:
   ```sh
   npx wrangler deploy
   ```
   Wrangler prints your worker URL, e.g. `https://usoschecker-key-proxy.<subdomain>.workers.dev`.
6. Open **Vistula Checker → Account → External key service (HTTPS)**, paste the worker URL (and access token if set), tap **Test connection**, then sign in normally through Vistula USOS in your browser.

## Security & Privacy Notes

- **No Consumer Secret on devices:** `USOS_CONSUMER_KEY` and `USOS_CONSUMER_SECRET` stay exclusively inside encrypted Cloudflare Worker Secrets.
- **USOS password stays in Vistula browser:** The worker only signs OAuth 1.0a requests (`services/*`). Users log in directly on `usosapps.vistula.edu.pl` and enter a PIN/callback.
- **Stateless & strict allowlist:** The worker does not store user data, blocks path traversal / non-`services/*` endpoints, rejects injected `oauth_*` parameters, refuses upstream redirects, and sets `Cache-Control: no-store`.
- **Trust model:** Because OAuth 1.0a requests pass through this worker, whoever operates the worker can observe USOS responses and per-user `oauth_token` / `oauth_token_secret` headers in transit. Self-hosting on your own free Cloudflare account keeps full control in your hands.
