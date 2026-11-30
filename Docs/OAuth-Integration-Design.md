# Provider sign-in (OAuth / OpenID Connect)

**Owner:** Adrian Edwards
**Last updated:** 2026-11-30
**Status:** Implemented (backend and frontend) and verified with a live Microsoft sign-in in Docker; in review as PR #64. This is a team stretch goal with no sponsor requirement behind it.

## Overview

Users can sign in to KnowledgeBridge with a Microsoft account (work, school, or personal) instead of a password. Password login and registration are unchanged. After a provider sign-in the backend issues the same session JWT as password login, so the rest of the application cannot tell the two apart.

The code is provider-neutral OpenID Connect. Microsoft is the only provider today; adding another (for example Google) is a configuration entry and a factory method, not new flow code.

## Terms

| Term | Meaning |
|---|---|
| OAuth 2.0 | A standard for letting an application obtain limited access from another service without handling the user's password for that service |
| OpenID Connect (OIDC) | A login layer on OAuth. Besides access, the provider returns an *ID token* saying who the user is |
| Provider | The identity service, here Microsoft Entra ID (`login.microsoftonline.com`) |
| Client | The application asking the provider to sign a user in: the KnowledgeBridge backend |
| ID token | A JWT signed by the provider with claims about the user, such as `oid`, `tid`, `email`, and `name` |
| Claim | One field in a token, such as `email` or `iss` (issuer) |
| Redirect URI | Where the provider sends the browser after sign-in: our callback route |
| Authorization code | A one-time value returned through the browser after sign-in. It is not a token; the backend exchanges it server to server |
| State | A random value sent with the sign-in and expected back on the redirect, tying the redirect to a sign-in we started |
| PKCE | Proof Key for Code Exchange ("pixy"). We send a hash of a secret *verifier* at the start and the verifier itself when exchanging the code, proving the same party finished the sign-in |
| Nonce | A random value we send that the provider copies into the ID token, so a token cannot be replayed into another sign-in |
| JWKS | The provider's published public keys, used to check ID token signatures |
| Tenant | A Microsoft directory. Personal accounts all share the consumer tenant `9188040d-6c67-4c5b-b112-36a304b66dad` |
| Stateless backend | The backend keeps no per-user memory between requests, which is why in-progress sign-ins are stored in the database |

## Flow

```text
Login page → GET /api/auth/oidc/microsoft/start?origin=<frontend origin>
  backend stores {state hash, browser-binding hash, PKCE verifier, nonce, origin}; sets HttpOnly binding cookie
  302 → Microsoft sign-in and consent
Microsoft 302 → GET <origin>/api/auth/oidc/microsoft/callback?code&state   (binding cookie sent back)
  backend claims the attempt, exchanges code + verifier, validates the ID token, finds or creates the user
  302 → <origin>/?signin_code=<one-time handoff code>
Frontend → POST /api/auth/oidc/exchange {code}
  backend consumes the handoff code → 200 { token, expiresAt, user }   (same body as password login)
```

1. **Start.** The login page links to `/api/auth/oidc/microsoft/start` with its own origin (`window.location.origin`). The backend accepts only origins in `OIDC_FRONTEND_ORIGINS`, so it never redirects to an arbitrary site. It generates state, a browser-binding value, a PKCE verifier, and a nonce; stores hashes of state and binding plus the verifier, nonce, and origin; sets the binding as an HttpOnly cookie; and redirects to Microsoft.
2. **Sign-in at Microsoft.** KnowledgeBridge never sees the Microsoft password.
3. **Callback.** Microsoft redirects the browser to the callback with a code and the state. The request carries no KnowledgeBridge JWT, so the route is public; the state and binding cookie authorize it instead. The backend claims the matching attempt in one atomic statement, which also makes the state single-use.
4. **Code exchange and validation.** The backend sends the code, verifier, and client secret to Microsoft's token endpoint and validates the returned ID token (see [ID token checks](#id-token-checks)).
5. **Account.** The user is found by provider identity or created (see [Accounts](#accounts)).
6. **Handoff.** The backend cannot put the session JWT in a URL, where it could end up in history or logs. It stores a hash of a one-time handoff code, valid for one minute, and redirects to the frontend's `/?signin_code=…`. The frontend posts the code to `/api/auth/oidc/exchange` and receives the normal login response.

Any failure after the attempt is claimed deletes it and redirects to `<origin>/?signin_error=<reason>`.

## Routes

All are public in `SecurityConfiguration`; start and callback are browser navigations that answer with redirects.

| Method | Path | Result |
|---|---|---|
| `GET` | `/api/auth/providers` | `[{ "id": "microsoft", "displayName": "Microsoft" }]`, only configured providers |
| `GET` | `/api/auth/oidc/{provider}/start?origin=` | `302` to the provider and the binding cookie. `404` unknown provider, `400` origin not allowed |
| `GET` | `/api/auth/oidc/{provider}/callback` | `302` to `/?signin_code=` or `/?signin_error=`, and clears the cookie. `404` unknown provider |
| `POST` | `/api/auth/oidc/exchange` `{ "code": "…" }` | `200` login response. `401` unknown, used, or expired code, or disabled account. `400` blank code |

### Error reasons

| Reason | Meaning |
|---|---|
| `CANCELLED` | The user declined at Microsoft, or Microsoft returned an error |
| `EXPIRED` | No matching attempt: not started in this browser, older than ten minutes, or already used |
| `EMAIL_MISSING` | Microsoft sent no email address for a new account |
| `EMAIL_IN_USE` | Another account already uses the address (see [Accounts](#accounts)) |
| `FAILED` | Anything else; the exception class is logged, never token contents |

## Security decisions

### ID token checks

`OidcTokenVerifier` rejects the token unless all of these hold:

- RS256 signature by a key in Microsoft's JWKS (fetched on first use and cached).
- Not expired.
- `aud` contains our client id.
- `iss` equals `https://login.microsoftonline.com/{tid}/v2.0` for the token's own `tid`. Multitenant sign-in has no single issuer, so the template is checked. With a tenant id configured, `tid` must also equal it.
- `nonce` equals the attempt's nonce.
- `oid` is present.

### Accounts

- Identities are matched by provider, issuer, and `oid` in `user_identity`, never by email. `oid` is Microsoft's stable user id; `sub` differs per application.
- A new identity creates a `USER` account with no password. Admins promote it with the existing **Grant admin** flow.
- If the email already belongs to an account, sign-in is refused with `EMAIL_IN_USE` instead of linking. Microsoft did not include an email-verification claim in testing, so linking by email would let someone who registers a Microsoft account with another person's address take over that person's account. Linking from a signed-in profile is future work.
- If `email` is absent, `preferred_username` is used when it is an address; otherwise `EMAIL_MISSING`.
- Display names fall back to the email and are cut to 255 characters.
- Disabled accounts cannot exchange a handoff code.
- No KnowledgeBridge permission depends on an account's email, so an unverified address cannot grant access. With `OIDC_MICROSOFT_TENANT=common`, though, any directory's admin can set a user's `email` to an address they do not own and create an account that holds it first, blocking the real owner from registering. Deployments should set the tenant to our own tenant id. Requiring the `xms_edov` claim (email domain verified) would close this for `common`.

### Passwordless accounts

`app_user.password_hash` is nullable. Password login explicitly rejects a missing hash with the same generic `401` as a wrong password, so it does not reveal that an account uses Microsoft. Registration's `ON CONFLICT DO NOTHING` already prevents registering over an existing email, which is tested for passwordless accounts. Any future "set password" feature must require an authenticated session.

### Login forgery

Without a browser binding, an attacker could start a sign-in with their own Microsoft account and trick someone into opening the callback link, signing them into the attacker's account. The binding cookie (HttpOnly, `SameSite=Lax`, path `/api/auth/oidc`, `Secure` over HTTPS) ties each attempt to the browser that started it. `Lax` still sends the cookie on Microsoft's top-level redirect back.

### Storage and logging

- State, binding, and handoff values are stored only as SHA-256 hashes, so a database dump cannot complete or hijack a sign-in. The PKCE verifier and nonce must be readable to use and live at most ten minutes.
- Microsoft's access token is discarded; sign-in needs only the ID token.
- The client secret is redacted from `toString` and never logged. Callback failures log the exception class only.

## Data

Migration `V18__add_oidc_sign_in.sql`:

- `app_user.password_hash` becomes nullable.
- `user_identity`: `user_id` (cascade delete), `provider`, `issuer`, `subject`, `created_at`, `last_login_at`. Unique on (`provider`, `issuer`, `subject`) and on (`user_id`, `provider`).
- `oidc_login_attempt`: `state_hash` (unique), `browser_binding_hash`, `provider`, `code_verifier`, `nonce`, `frontend_origin`, `handoff_code_hash` (unique, nullable), `user_id` (nullable), `created_at`, `expires_at`. A check constraint requires `handoff_code_hash` and `user_id` to be set together. Starting a sign-in deletes expired rows; `expires_at` is indexed.

## Components

Package `com.capstone.knowledgebridge.auth.oidc`:

| Class | Responsibility |
|---|---|
| `OidcProperties` | `knowledgebridge.oidc.*` settings |
| `OidcProvider` | One provider's endpoints, scope, subject claim, and issuer rule; `microsoft(...)` factory |
| `OidcProviders` | Providers with complete credentials |
| `OidcSignInService` | Start, callback, and handoff exchange |
| `OidcLoginAttempts` | Atomic reads and writes of `oidc_login_attempt` |
| `OidcTokenClient` | Code exchange at the token endpoint |
| `OidcTokenVerifier` | ID token validation |
| `OidcAccounts` | Find or create the user; load enabled users |
| `OidcController` | Routes and the binding cookie |
| `OidcConfiguration` | Wiring; HTTP timeouts of ten seconds |

`auth.SessionIssuer` issues the session JWT for password login, registration, and provider sign-in.

## Configuration

| Variable | Purpose | Default |
|---|---|---|
| `OIDC_MICROSOFT_CLIENT_ID` | Entra ID application (client) id. Blank disables Microsoft sign-in | none |
| `OIDC_MICROSOFT_CLIENT_SECRET` | Client secret **value**. Never committed or logged | none |
| `OIDC_MICROSOFT_TENANT` | `common` for work, school, and personal accounts, or a tenant id to allow one directory. Use a tenant id outside local development (see [Accounts](#accounts)) | `common` |
| `OIDC_FRONTEND_ORIGINS` | Comma-separated origins the backend may redirect to | `http://localhost:5173,http://localhost:3000` |

Ten-minute sign-in and one-minute handoff lifetimes are set in `application.properties`.

### Entra ID app registration

1. In [entra.microsoft.com](https://entra.microsoft.com), open **App registrations → New registration**. A school directory that blocks app registration needs a personal Microsoft account with its own free tenant instead.
2. Supported account types: **any organizational directory and personal Microsoft accounts**.
3. Add **Web** redirect URIs for each frontend origin: `http://localhost:5173/api/auth/oidc/microsoft/callback` and `http://localhost:3000/api/auth/oidc/microsoft/callback`. Leave implicit and hybrid grants unchecked.
4. Copy the **Application (client) ID**. Under **Certificates & secrets**, create a secret and copy its **Value**, which is shown once.
5. Under **API permissions**, add Microsoft Graph delegated `openid`, `profile`, and `email`.
6. Optional: under **Token configuration**, add the `email` optional claim to the ID token.

School and work directories may require their own admin's consent before members can use an outside application, so test with personal accounts.

## Adding a provider

1. Add a settings record to `OidcProperties` and a factory method to `OidcProvider` with the endpoints, scope, subject claim (`sub` for most providers), and issuer rule (usually an exact match).
2. Add it to the stream in `OidcProviders.from`.
3. Add the variables to `application.properties`, `compose.yaml`, `.env`, and `.env.example`, and register the callback URI with the provider.

## Out of scope

- Linking a provider to an existing password account.
- Signing out of the provider.
- Keeping provider access or refresh tokens to call provider APIs (for example Teams).
- Providers other than Microsoft.

## Follow-ups

- Password login skips the bcrypt check when no account or no password exists, so response time can hint that an email has an account. Low impact, because registration already reports taken emails.
- Three SHA-256 helpers in the backend could be merged into one.
- Four migration upgrade tests hard-code `migrationsExecuted` counts although `validate()` already proves every migration ran; confirm whether that is intentional.

## Considered and rejected: OAuth for the Jira connection

OAuth for connecting Jira was evaluated first and rejected. Atlassian recommends API tokens for backend services like ours, a spike against its Rovo MCP server failed after consent, and the existing API-token connection already works. Provider sign-in was chosen instead because it reaches every user and changes nothing that already works.

## Verification log

| Date | Check | Result |
|---|---|---|
| 2026-11-29 | Microsoft spike: tenant `common`, code flow with PKCE and nonce, redirect `http://localhost:5173/api/auth/oidc/microsoft/callback`, personal account | Code exchanged with the client secret. ID token RS256 signature valid against JWKS; `aud`, `nonce`, `exp` valid; `iss` equals `https://login.microsoftonline.com/{tid}/v2.0` |
| 2026-11-29 | Backend `./gradlew check` | 615 tests pass; `auth.oidc` at 100% line and branch coverage |
| 2026-11-29 | Live sign-in in Docker with a personal Microsoft account through the login page | Signed in; passwordless `USER` account created and session issued |
| 2026-11-30 | Pre-PR review: backend `./gradlew check`; frontend `format:check`, `lint`, `test`, `build` | All pass (615 backend tests, 109 frontend tests) |

Claims returned for a personal Microsoft account: `aio`, `aud`, `email`, `exp`, `iat`, `iss`, `name`, `nbf`, `nonce`, `oid`, `preferred_username`, `sub`, `tid`, `ver`. No email-verification claim (`xms_edov`) was present.
