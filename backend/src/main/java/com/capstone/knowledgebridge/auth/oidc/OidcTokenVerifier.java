package com.capstone.knowledgebridge.auth.oidc;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Stream;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.util.StringUtils;

/**
 * Validates a provider's ID token: signature against the provider's published keys, expiry, audience (our client id),
 * issuer, the nonce we sent, and a present subject. Decoders are created on first use and cache the provider's keys.
 */
public class OidcTokenVerifier {

	/** The person behind a validated ID token. {@code email} is null when the provider sent no usable address. */
	public record VerifiedIdentity(String issuer, String subject, String email, String name) {
	}

	private final Function<OidcProvider, NimbusJwtDecoder> decoderFactory;

	private final Map<String, NimbusJwtDecoder> decoders = new ConcurrentHashMap<>();

	OidcTokenVerifier(Function<OidcProvider, NimbusJwtDecoder> decoderFactory) {
		this.decoderFactory = decoderFactory;
	}

	/**
	 * @throws JwtException
	 *             when the token is malformed, unsigned by the provider, or fails any check
	 */
	public VerifiedIdentity verify(OidcProvider provider, String idToken, String expectedNonce) {
		Jwt jwt = decoders.computeIfAbsent(provider.id(), id -> validating(provider)).decode(idToken);
		if (!expectedNonce.equals(jwt.getClaimAsString("nonce"))) {
			throw new JwtException("ID token nonce does not match the sign-in attempt");
		}
		// Some accounts carry no email claim; preferred_username is used only when it is an address.
		String email = Stream.of(jwt.getClaimAsString("email"), jwt.getClaimAsString("preferred_username"))
				.filter(value -> value != null && value.contains("@")).findFirst().orElse(null);
		return new VerifiedIdentity(jwt.getClaimAsString("iss"), jwt.getClaimAsString(provider.subjectClaim()), email,
				jwt.getClaimAsString("name"));
	}

	private NimbusJwtDecoder validating(OidcProvider provider) {
		NimbusJwtDecoder decoder = decoderFactory.apply(provider);
		OAuth2Error wrongIssuer = new OAuth2Error("invalid_token", "ID token issuer is not accepted", null);
		decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(),
				new JwtClaimValidator<List<String>>("aud",
						audience -> Objects.requireNonNullElse(audience, List.of()).contains(provider.clientId())),
				new JwtClaimValidator<String>(provider.subjectClaim(), StringUtils::hasText),
				jwt -> provider.issuerAccepted().test(jwt)
						? OAuth2TokenValidatorResult.success()
						: OAuth2TokenValidatorResult.failure(wrongIssuer)));
		return decoder;
	}

}
