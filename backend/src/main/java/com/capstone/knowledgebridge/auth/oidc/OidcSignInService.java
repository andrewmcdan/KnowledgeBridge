package com.capstone.knowledgebridge.auth.oidc;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.capstone.knowledgebridge.auth.AuthController.LoginResponse;
import com.capstone.knowledgebridge.auth.SessionIssuer;
import com.capstone.knowledgebridge.auth.oidc.OidcLoginAttempts.Attempt;
import com.capstone.knowledgebridge.auth.oidc.OidcSignInException.Reason;
import com.capstone.knowledgebridge.auth.oidc.OidcTokenVerifier.VerifiedIdentity;

/**
 * Runs provider sign-in: start (state, PKCE, nonce, browser binding), callback (code exchange, ID token validation,
 * account lookup, one-time handoff code), and the handoff exchange for a session JWT. See
 * Docs/OAuth-Integration-Design.md.
 */
public class OidcSignInService {

	private static final Logger log = LoggerFactory.getLogger(OidcSignInService.class);

	/** The redirect to the provider and the browser-binding value for the HttpOnly cookie. */
	public record Start(String authorizationUrl, String browserBinding) {
	}

	private final OidcProperties properties;

	private final OidcProviders providers;

	private final OidcLoginAttempts attempts;

	private final OidcTokenClient tokenClient;

	private final OidcTokenVerifier verifier;

	private final OidcAccounts accounts;

	private final SessionIssuer sessions;

	OidcSignInService(OidcProperties properties, OidcProviders providers, OidcLoginAttempts attempts,
			OidcTokenClient tokenClient, OidcTokenVerifier verifier, OidcAccounts accounts, SessionIssuer sessions) {
		this.properties = properties;
		this.providers = providers;
		this.attempts = attempts;
		this.tokenClient = tokenClient;
		this.verifier = verifier;
		this.accounts = accounts;
		this.sessions = sessions;
	}

	/**
	 * @param frontendOrigin
	 *            the origin the browser started from; must be configured, so the backend never redirects to an
	 *            arbitrary site
	 */
	public Start start(String providerId, String frontendOrigin) {
		OidcProvider provider = provider(providerId);
		if (!properties.frontendOrigins().contains(frontendOrigin)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Origin is not an allowed frontend");
		}
		String state = OidcSecrets.random();
		String binding = OidcSecrets.random();
		String verifierValue = OidcSecrets.random();
		String nonce = OidcSecrets.random();
		attempts.create(provider.id(), OidcSecrets.hash(state), OidcSecrets.hash(binding), verifierValue, nonce,
				frontendOrigin, properties.loginTtl());

		Map<String, String> query = new LinkedHashMap<>();
		query.put("client_id", provider.clientId());
		query.put("response_type", "code");
		query.put("redirect_uri", callbackUri(frontendOrigin, provider));
		query.put("scope", provider.scope());
		query.put("state", state);
		query.put("nonce", nonce);
		query.put("code_challenge", OidcSecrets.challenge(verifierValue));
		query.put("code_challenge_method", "S256");
		query.put("prompt", "select_account");
		String encoded = query.entrySet().stream()
				.map(entry -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
				.collect(Collectors.joining("&"));
		return new Start(provider.authorizationUri() + "?" + encoded, binding);
	}

	/**
	 * Completes the provider redirect and returns where to send the browser: the frontend callback with a handoff code,
	 * or the login page with an error reason. Failures never reveal tokens or claims.
	 */
	public String callback(String providerId, String state, String code, String error, String browserBinding) {
		OidcProvider provider = provider(providerId);
		Optional<Attempt> claimed = attempts.claim(provider.id(), hashOrEmpty(state), hashOrEmpty(browserBinding));
		if (claimed.isEmpty()) {
			log.info("Rejected {} sign-in callback: no matching attempt for this browser", providerId);
			return properties.frontendOrigins().getFirst() + "/login?error=" + Reason.EXPIRED;
		}
		Attempt attempt = claimed.get();
		try {
			if (error != null) {
				throw new OidcSignInException(Reason.CANCELLED);
			}
			String idToken = tokenClient.exchange(provider, code, callbackUri(attempt.frontendOrigin(), provider),
					attempt.codeVerifier());
			VerifiedIdentity identity = verifier.verify(provider, idToken, attempt.nonce());
			long userId = accounts.findOrCreate(provider.id(), identity);
			String handoff = OidcSecrets.random();
			attempts.complete(attempt.id(), OidcSecrets.hash(handoff), userId, properties.handoffTtl());
			log.info("Completed {} sign-in for user {}", provider.id(), userId);
			return attempt.frontendOrigin() + "/auth/callback?code=" + handoff;
		} catch (OidcSignInException exception) {
			log.info("Rejected {} sign-in callback: {}", providerId, exception.reason());
			return failed(attempt, exception.reason());
		} catch (RuntimeException exception) {
			// Class name only: messages from token or JWT libraries can quote token contents.
			log.warn("Failed {} sign-in callback: {}", providerId, exception.getClass().getName());
			return failed(attempt, Reason.FAILED);
		}
	}

	/** Exchanges a one-time handoff code for a session; empty when the code is unknown, used, or expired. */
	public Optional<LoginResponse> exchange(String handoffCode) {
		return attempts.consumeHandoff(OidcSecrets.hash(handoffCode)).flatMap(accounts::enabledUser)
				.map(sessions::issue);
	}

	private OidcProvider provider(String id) {
		return providers.find(id)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown sign-in provider"));
	}

	private String failed(Attempt attempt, Reason reason) {
		attempts.delete(attempt.id());
		return attempt.frontendOrigin() + "/login?error=" + reason;
	}

	private static String hashOrEmpty(String value) {
		return OidcSecrets.hash(value == null ? "" : value);
	}

	static String callbackUri(String frontendOrigin, OidcProvider provider) {
		return frontendOrigin + "/api/auth/oidc/" + provider.id() + "/callback";
	}

}
