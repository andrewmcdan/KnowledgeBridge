package com.capstone.knowledgebridge.auth.oidc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.capstone.knowledgebridge.auth.oidc.OidcTokenVerifier.VerifiedIdentity;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

class OidcComponentsTests {

	private static final String CLIENT = "test-client";

	private static final String TENANT = "11111111-1111-1111-1111-111111111111";

	private static final String NONCE = "expected-nonce";

	private static RSAPublicKey publicKey;

	private static NimbusJwtEncoder encoder;

	@BeforeAll
	static void signingKey() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair pair = generator.generateKeyPair();
		publicKey = (RSAPublicKey) pair.getPublic();
		RSAKey jwk = new RSAKey.Builder(publicKey).privateKey((RSAPrivateKey) pair.getPrivate()).keyID("test-key")
				.build();
		encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
	}

	@Test
	void validMicrosoftTokenYieldsTheStableIdentityAndCachesTheDecoder() {
		AtomicInteger decodersCreated = new AtomicInteger();
		OidcTokenVerifier verifier = new OidcTokenVerifier(provider -> {
			decodersCreated.incrementAndGet();
			return NimbusJwtDecoder.withPublicKey(publicKey).build();
		});
		OidcProvider provider = microsoft("common");

		VerifiedIdentity identity = verifier.verify(provider, token(claims -> {
		}), NONCE);
		verifier.verify(provider, token(claims -> {
		}), NONCE);

		assertThat(identity).isEqualTo(new VerifiedIdentity(issuer(TENANT), "object-id", "reader@example.test",
				"Reader Name"));
		assertThat(decodersCreated).hasValue(1);
	}

	@Test
	void preferredUsernameIsUsedOnlyWhenItIsAnAddress() {
		OidcTokenVerifier verifier = localVerifier();
		OidcProvider provider = microsoft("common");

		assertThat(verifier.verify(provider, token(claims -> {
			claims.remove("email");
			claims.put("preferred_username", "fallback@example.test");
		}), NONCE).email()).isEqualTo("fallback@example.test");
		assertThat(verifier.verify(provider, token(claims -> {
			claims.remove("email");
			claims.put("preferred_username", "not-an-address");
		}), NONCE).email()).isNull();
	}

	@Test
	void tokensFailingAnyCheckAreRejected() {
		OidcTokenVerifier verifier = localVerifier();
		OidcProvider provider = microsoft("common");

		assertThatThrownBy(() -> verifier.verify(provider, token(claims -> {
		}), "other-nonce")).isInstanceOf(JwtException.class).hasMessageContaining("nonce");
		List<Consumer<Map<String, Object>>> invalid = List.of(claims -> claims.put("aud", List.of("another-client")),
				claims -> claims.remove("aud"), claims -> claims.remove("oid"),
				claims -> claims.put("iss", issuer("22222222-2222-2222-2222-222222222222")),
				claims -> {
					claims.put("iat", Instant.now().minus(Duration.ofHours(2)));
					claims.put("exp", Instant.now().minus(Duration.ofHours(1)));
				});
		for (Consumer<Map<String, Object>> change : invalid) {
			assertThatThrownBy(() -> verifier.verify(provider, token(change), NONCE)).isInstanceOf(JwtException.class);
		}
	}

	@Test
	void tenantSpecificRegistrationsAcceptOnlyTheirDirectory() {
		OidcTokenVerifier verifier = localVerifier();
		OidcProvider ownTenant = microsoft(TENANT);

		assertThat(verifier.verify(ownTenant, token(claims -> {
		}), NONCE).subject()).isEqualTo("object-id");
		String otherTenant = "33333333-3333-3333-3333-333333333333";
		assertThatThrownBy(() -> verifier.verify(ownTenant, token(claims -> {
			claims.put("tid", otherTenant);
			claims.put("iss", issuer(otherTenant));
		}), NONCE)).isInstanceOf(JwtException.class);
	}

	@Test
	void providersAreEnabledOnlyWithCompleteCredentialsAndNeverPrintSecrets() {
		assertThat(providers("client", "secret").enabled()).extracting(OidcProvider::id).containsExactly("microsoft");
		assertThat(providers("client", "secret").find("microsoft")).isPresent();
		assertThat(providers("client", "secret").find("google")).isEmpty();
		assertThat(providers("", "secret").enabled()).isEmpty();
		assertThat(providers("client", " ").enabled()).isEmpty();

		OidcProvider provider = microsoft("common");
		assertThat(provider.toString()).doesNotContain("test-secret").contains("<redacted>");
		assertThat(new OidcProperties.Microsoft(CLIENT, "test-secret", "common").toString())
				.doesNotContain("test-secret").contains("<redacted>");
		assertThat(provider.authorizationUri())
				.hasToString("https://login.microsoftonline.com/common/oauth2/v2.0/authorize");
		assertThat(provider.tokenUri()).hasToString("https://login.microsoftonline.com/common/oauth2/v2.0/token");
		assertThat(provider.jwkSetUri()).hasToString("https://login.microsoftonline.com/common/discovery/v2.0/keys");
	}

	@Test
	void secretsAreRandomAndHashesMatchTheStandards() {
		assertThat(OidcSecrets.random()).hasSize(43).isNotEqualTo(OidcSecrets.random());
		assertThat(OidcSecrets.hash("abc"))
				.isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
		// RFC 7636 appendix B.
		assertThat(OidcSecrets.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
				.isEqualTo("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
		assertThatThrownBy(() -> OidcSecrets.digest("NOT-AN-ALGORITHM", "x")).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("NOT-AN-ALGORITHM");
	}

	@Test
	void tokenClientPostsTheCodeAndRequiresAnIdToken() {
		RestClient.Builder builder = RestClient.builder();
		MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
		OidcTokenClient client = new OidcTokenClient(builder);
		OidcProvider provider = microsoft("common");
		String tokenUrl = "https://login.microsoftonline.com/common/oauth2/v2.0/token";
		server.expect(requestTo(tokenUrl)).andExpect(method(HttpMethod.POST))
				.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
				.andExpect(content().formDataContains(Map.of("grant_type", "authorization_code", "code", "the-code",
						"redirect_uri", "http://localhost:5173/cb", "code_verifier", "the-verifier", "client_id",
						CLIENT,
						"client_secret", "test-secret")))
				.andRespond(withSuccess("{\"id_token\":\"signed\",\"access_token\":\"unused\"}",
						MediaType.APPLICATION_JSON));
		server.expect(requestTo(tokenUrl)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

		assertThat(client.exchange(provider, "the-code", "http://localhost:5173/cb", "the-verifier"))
				.isEqualTo("signed");
		assertThatThrownBy(() -> client.exchange(provider, "the-code", "http://localhost:5173/cb", "the-verifier"))
				.isInstanceOf(RestClientException.class).hasMessageContaining("no ID token");
		server.verify();
	}

	@Test
	void configurationBuildsClientsWithoutContactingAProvider() {
		OidcConfiguration configuration = new OidcConfiguration();
		assertThat(configuration.oidcTokenClient()).isNotNull();
		assertThat(configuration.oidcTokenVerifier()).isNotNull();
		assertThat(OidcConfiguration.remoteDecoder(microsoft("common"))).isNotNull();
		assertThatThrownBy(() -> configuration.oidcTokenVerifier().verify(microsoft("common"), "not-a-jwt", NONCE))
				.isInstanceOf(JwtException.class);
	}

	private static OidcTokenVerifier localVerifier() {
		return new OidcTokenVerifier(provider -> NimbusJwtDecoder.withPublicKey(publicKey).build());
	}

	private static OidcProvider microsoft(String tenant) {
		return OidcProvider.microsoft(new OidcProperties.Microsoft(CLIENT, "test-secret", tenant));
	}

	private static OidcProviders providers(String clientId, String secret) {
		return OidcProviders.from(new OidcProperties(List.of(), Duration.ofMinutes(10), Duration.ofMinutes(1),
				new OidcProperties.Microsoft(clientId, secret, "common")));
	}

	private static String issuer(String tenant) {
		return "https://login.microsoftonline.com/" + tenant + "/v2.0";
	}

	/** A Microsoft-shaped ID token signed with the test key, adjusted by {@code change}. */
	private static String token(Consumer<Map<String, Object>> change) {
		Instant now = Instant.now();
		Map<String, Object> claims = new HashMap<>(Map.of("iss", issuer(TENANT), "aud", List.of(CLIENT),
				"tid", TENANT, "oid", "object-id", "sub", "pairwise-subject", "nonce", NONCE, "email",
				"reader@example.test", "name", "Reader Name", "iat", now, "exp", now.plus(Duration.ofMinutes(5))));
		change.accept(claims);
		JwtClaimsSet.Builder builder = JwtClaimsSet.builder();
		claims.forEach(builder::claim);
		return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(),
				builder.build())).getTokenValue();
	}

}
